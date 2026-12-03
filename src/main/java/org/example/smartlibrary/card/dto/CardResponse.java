package org.example.smartlibrary.card.dto;

import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Card metadata. {@code synced} holds the last values read from the chip at {@code synced.at};
 * they are a cached copy, not the live state of the applet.
 */
public record CardResponse(
        Long id,
        String cardUid,
        Long studentId,
        CardIssuanceStatus issuanceStatus,
        CardManagementStatus managementStatus,
        boolean current,
        LocalDate expiresOn,
        Instant issuedAt,
        SyncedChipState synced,
        Instant createdAt,
        Instant updatedAt
) {
    public record SyncedChipState(Integer appletState, Integer pinTriesLeft, Integer pukTriesLeft,
                                  Long counter, Long balanceVnd, Long debtVnd, Instant at) {
    }
}
