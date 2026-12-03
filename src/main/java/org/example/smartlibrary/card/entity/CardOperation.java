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
 * Journal entry of one operation sent (or about to be sent) to a card. Read-only in this phase.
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
}
