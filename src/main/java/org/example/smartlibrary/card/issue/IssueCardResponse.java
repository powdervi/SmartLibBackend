package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.entity.CardOperationStatus;
import org.example.smartlibrary.cardgateway.codec.ChipState;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Result of ISSUE_CARD or of its reconciliation. Contains no PIN and no PUK (M2-D2, Master Spec §4.2/§4.3).
 * {@code chip} is the GET_STATUS read in the same exclusive unit; null on a replay or when it could not be read.
 */
public record IssueCardResponse(
        long operationId,
        CardOperationStatus operationStatus,
        long cardId,
        String cardUid,
        long studentId,
        CardIssuanceStatus issuanceStatus,
        CardManagementStatus managementStatus,
        LocalDate expiresOn,
        Instant issuedAt,
        boolean replayed,
        Chip chip) {

    public record Chip(ChipState appletState, int pinTriesLeft, int pukTriesLeft, Instant readAt) {
    }
}
