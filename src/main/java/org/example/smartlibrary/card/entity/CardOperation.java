package org.example.smartlibrary.card.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.smartlibrary.common.persistence.BaseEntity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Journal entry of one operation sent (or about to be sent) to a card. Written only by the card-write
 * workflows (ISSUE_CARD so far), each state change in its own short DB transaction, never around card I/O.
 * {@code idempotencyKey} is unique so a retried client request maps to the same operation.
 */
@Getter
@Entity
@Table(name = "card_operations")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CardOperation extends BaseEntity {

    @Column(name = "idempotency_key", nullable = false, length = 80)
    private String idempotencyKey;

    @Column(name = "card_id", nullable = false)
    private Long cardId;

    @Column(name = "actor_user_id", nullable = false)
    private Long actorUserId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "operation_type", nullable = false, length = 24)
    private CardOperationType operationType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private CardOperationStatus status;

    @Column(name = "sw_hex", columnDefinition = "char(4)")
    private String swHex;

    @Column(name = "book_copy_code", columnDefinition = "char(16)")
    private String bookCopyCode;

    @Column(name = "amount_vnd")
    private Long amountVnd;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    /** Prefix of {@code failureReason} for an operation whose command never reached the card. */
    public static final String NOT_SENT = "NOT_SENT";
    /** Prefix for a command the card answered with a non-9000 status word (not applied, per the Contract). */
    public static final String REJECTED = "REJECTED";
    /** Prefix for an UNKNOWN operation that reconciliation proved was not applied (card still blank). */
    public static final String NOT_APPLIED = "NOT_APPLIED";

    private static final int REASON_MAX = 255;

    /** New journal entry, not sent yet. Commit it before the command can reach the card. */
    public static CardOperation prepare(String idempotencyKey, Long cardId, Long actorUserId, CardOperationType type) {
        CardOperation op = new CardOperation();
        op.idempotencyKey = idempotencyKey;
        op.cardId = cardId;
        op.actorUserId = actorUserId;
        op.operationType = type;
        op.status = CardOperationStatus.PREPARED;
        return op;
    }

    /** Committed right before the command is transmitted: from here on, a lost response means UNKNOWN. */
    public void markInFlight(Instant now) {
        requireStatus(CardOperationStatus.PREPARED);
        status = CardOperationStatus.IN_FLIGHT;
        startedAt = now;
    }

    public void succeed(String sw, Instant now) {
        requireStatus(CardOperationStatus.IN_FLIGHT);
        status = CardOperationStatus.SUCCEEDED;
        swHex = sw;
        completedAt = now;
    }

    /** The command was never transmitted (or the request was abandoned before it was). */
    public void failNotSent(String reason, Instant now) {
        requireStatus(CardOperationStatus.PREPARED, CardOperationStatus.IN_FLIGHT);
        fail(null, NOT_SENT + ": " + reason, now);
    }

    /** The card answered with an error status word: the Contract guarantees no state change. */
    public void failRejected(String sw, String reason, Instant now) {
        requireStatus(CardOperationStatus.IN_FLIGHT);
        fail(sw, REJECTED + ": " + reason, now);
    }

    /** The command may have reached the card but no status word came back. Never retried automatically. */
    public void markUnknown(String reason, Instant now) {
        requireStatus(CardOperationStatus.IN_FLIGHT, CardOperationStatus.UNKNOWN);
        status = CardOperationStatus.UNKNOWN;
        failureReason = truncate(reason);
        completedAt = now;
    }

    /** Reconciliation read the card and found the operation applied. */
    public void reconcileApplied(Instant now) {
        requireStatus(CardOperationStatus.UNKNOWN);
        status = CardOperationStatus.RECONCILED;
        failureReason = truncate("APPLIED: confirmed by GET_STATUS");
        completedAt = now;
    }

    /** Reconciliation read the (same) card and found it still blank: not applied. */
    public void reconcileNotApplied(Instant now) {
        requireStatus(CardOperationStatus.UNKNOWN);
        fail(null, NOT_APPLIED + ": card still blank, confirmed by GET_STATUS", now);
    }

    public boolean isSuccessful() {
        return status == CardOperationStatus.SUCCEEDED || status == CardOperationStatus.RECONCILED;
    }

    private void fail(String sw, String reason, Instant now) {
        status = CardOperationStatus.FAILED;
        swHex = sw;
        failureReason = truncate(reason);
        completedAt = now;
    }

    private void requireStatus(CardOperationStatus... allowed) {
        for (CardOperationStatus s : allowed) {
            if (status == s) {
                return;
            }
        }
        throw new IllegalStateException("Operation " + getId() + " is " + status);
    }

    private static String truncate(String reason) {
        return reason == null || reason.length() <= REASON_MAX ? reason : reason.substring(0, REASON_MAX);
    }
}
