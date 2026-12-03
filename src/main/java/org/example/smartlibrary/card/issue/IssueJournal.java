package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.entity.CardOperation;
import org.example.smartlibrary.card.entity.CardOperationStatus;
import org.example.smartlibrary.card.entity.CardOperationType;
import org.example.smartlibrary.card.repository.CardOperationRepository;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The ISSUE_CARD operation journal ({@code cards} + {@code card_operations}). Every method is ONE short DB
 * transaction that commits on return; none of them is ever called while a DB transaction is held around card I/O.
 * The card is never assumed rolled back by MySQL: a row reaches ISSUED/FAILED only from evidence (status word,
 * transport delivery, GET_STATUS during reconciliation).
 *
 * <pre>
 *   PREPARED ──markInFlight──► IN_FLIGHT ──9000──► SUCCEEDED            (card ISSUED)
 *      │                          ├─ non-9000 SW ─► FAILED  REJECTED    (card FAILED, slot freed)
 *      │                          ├─ NOT_SENT ────► FAILED  NOT_SENT    (card FAILED)
 *      │                          └─ lost reply ──► UNKNOWN             (card UNKNOWN, slot kept)
 *      └─ never sent ─► FAILED NOT_SENT                  UNKNOWN ─reconcile─► RECONCILED (ISSUED) | FAILED NOT_APPLIED
 * </pre>
 * {@code NOT_SENT} is stored as status FAILED with a {@code NOT_SENT:} reason prefix (schema enum has no NOT_SENT).
 */
@Component
public class IssueJournal {

    private static final int UID_ATTEMPTS = 5;

    /** Immutable snapshot of an ISSUE operation and its card, safe to use outside a transaction. */
    public record View(long operationId, String idempotencyKey, CardOperationType type, CardOperationStatus status,
                       String swHex, String failureReason, long actorUserId, long cardId, String cardUid,
                       long studentId, LocalDate expiresOn, CardIssuanceStatus issuanceStatus,
                       CardManagementStatus managementStatus, Instant issuedAt) {
    }

    private final CardRepository cards;
    private final CardOperationRepository operations;
    private final CardIdGenerator cardIds;
    private final TransactionTemplate tx;
    private final Clock clock;

    public IssueJournal(CardRepository cards, CardOperationRepository operations, CardIdGenerator cardIds,
                        PlatformTransactionManager transactionManager, Clock clock) {
        this.cards = cards;
        this.operations = operations;
        this.cardIds = cardIds;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public Optional<View> findByKey(String idempotencyKey) {
        return inTx(() -> operations.findByIdempotencyKey(idempotencyKey).map(this::view));
    }

    public View load(long operationId) {
        return inTx(() -> view(operation(operationId)));
    }

    public boolean studentHasCurrentCard(long studentId) {
        return inTx(() -> cards.existsByCurrentStudentId(studentId));
    }

    /** Creates the PENDING card (new unique CardID) and the PREPARED operation. Nothing has been sent yet. */
    public View prepare(String idempotencyKey, long studentId, long actorUserId, LocalDate expiresOn) {
        return inTx(() -> {
            if (cards.existsByCurrentStudentId(studentId)) {
                throw new BusinessException(ErrorCode.STUDENT_ALREADY_HAS_CARD);
            }
            Card card = cards.saveAndFlush(Card.pending(studentId, uniqueCardUid(), expiresOn));
            CardOperation op = operations.saveAndFlush(
                    CardOperation.prepare(idempotencyKey, card.getId(), actorUserId, CardOperationType.ISSUE_CARD));
            return view(op, card);
        });
    }

    /** Committed immediately before ISSUE_CARD is transmitted. */
    public void markInFlight(long operationId) {
        inTx(() -> {
            operation(operationId).markInFlight(clock.instant());
            return null;
        });
    }

    /** ISSUE_CARD answered 9000. {@code after} is the read-back GET_STATUS, null if it could not be read. */
    public View succeed(long operationId, ChipStatus after) {
        return inTx(() -> {
            CardOperation op = operation(operationId);
            Card card = card(op);
            Instant now = clock.instant();
            op.succeed("9000", now);
            card.markIssued(now);
            record(card, after, now);
            return view(op, card);
        });
    }

    public View failNotSent(long operationId, String reason) {
        return inTx(() -> {
            CardOperation op = operation(operationId);
            Card card = card(op);
            op.failNotSent(reason, clock.instant());
            card.markFailed();
            return view(op, card);
        });
    }

    public View failRejected(long operationId, String swHex, String reason) {
        return inTx(() -> {
            CardOperation op = operation(operationId);
            Card card = card(op);
            op.failRejected(swHex, reason, clock.instant());
            card.markFailed();
            return view(op, card);
        });
    }

    public View markUnknown(long operationId, String reason) {
        return inTx(() -> {
            CardOperation op = operation(operationId);
            Card card = card(op);
            op.markUnknown(reason, clock.instant());
            card.markUnknown();
            return view(op, card);
        });
    }

    public View reconcileApplied(long operationId, ChipStatus observed) {
        return inTx(() -> {
            CardOperation op = operation(operationId);
            Card card = card(op);
            Instant now = clock.instant();
            op.reconcileApplied(now);
            card.markIssued(now);
            record(card, observed, now);
            return view(op, card);
        });
    }

    public View reconcileNotApplied(long operationId, ChipStatus observed) {
        return inTx(() -> {
            CardOperation op = operation(operationId);
            Card card = card(op);
            Instant now = clock.instant();
            op.reconcileNotApplied(now);
            card.markFailed();
            record(card, observed, now);
            return view(op, card);
        });
    }

    private String uniqueCardUid() {
        for (int i = 0; i < UID_ATTEMPTS; i++) {
            String uid = cardIds.next();
            if (!cards.existsByCardUid(uid)) {
                return uid;
            }
        }
        throw new IllegalStateException("Could not generate a unique CardID in " + UID_ATTEMPTS + " attempts");
    }

    private static void record(Card card, ChipStatus status, Instant now) {
        if (status != null) {
            card.recordChipStatus(status.state().code(), status.pinTriesLeft(), status.pukTriesLeft(), now);
        }
    }

    private CardOperation operation(long operationId) {
        return operations.findById(operationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CARD_OPERATION_NOT_FOUND));
    }

    private Card card(CardOperation op) {
        return cards.findById(op.getCardId()).orElseThrow(() -> new IllegalStateException(
                "Card " + op.getCardId() + " of operation " + op.getId() + " is missing"));
    }

    private View view(CardOperation op) {
        return view(op, card(op));
    }

    private static View view(CardOperation op, Card card) {
        return new View(op.getId(), op.getIdempotencyKey(), op.getOperationType(), op.getStatus(), op.getSwHex(),
                op.getFailureReason(), op.getActorUserId(), card.getId(), card.getCardUid(), card.getStudentId(),
                card.getExpiresOn(), card.getIssuanceStatus(), card.getManagementStatus(), card.getIssuedAt());
    }

    /**
     * Runs {@code work} in a transaction that commits on return (PROPAGATION_REQUIRED: callers hold no transaction,
     * so each call is its own; integration tests join their rolled-back test transaction). The explicit flush makes
     * the state change reach the database inside the step, not at some later commit.
     */
    private <T> T inTx(Supplier<T> work) {
        return tx.execute(status -> {
            T result = work.get();
            operations.flush();
            return result;
        });
    }
}
