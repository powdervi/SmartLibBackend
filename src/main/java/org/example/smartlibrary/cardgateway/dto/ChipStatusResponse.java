package org.example.smartlibrary.cardgateway.dto;

import org.example.smartlibrary.cardgateway.codec.ChipState;

import java.time.Instant;

/**
 * Read from the chip by GET_STATUS just now ({@code readAt}); never synthesised from MySQL.
 * {@code cardId}/{@code studentId} come from MySQL by CardID and are null for an unknown or blank chip.
 */
public record ChipStatusResponse(
        String cardUid,
        ChipState appletState,
        int pinTriesLeft,
        int pukTriesLeft,
        Instant readAt,
        Long cardId,
        Long studentId
) {
}
