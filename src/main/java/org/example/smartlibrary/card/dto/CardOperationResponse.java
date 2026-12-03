package org.example.smartlibrary.card.dto;

import org.example.smartlibrary.card.entity.CardOperationStatus;
import org.example.smartlibrary.card.entity.CardOperationType;

import java.time.Instant;

/** The idempotency key is internal plumbing and is intentionally not exposed. */
public record CardOperationResponse(
        Long id,
        Long cardId,
        Long actorUserId,
        CardOperationType operationType,
        CardOperationStatus status,
        String swHex,
        String bookCopyCode,
        Long amountVnd,
        String failureReason,
        Instant startedAt,
        Instant completedAt,
        Instant createdAt
) {
}
