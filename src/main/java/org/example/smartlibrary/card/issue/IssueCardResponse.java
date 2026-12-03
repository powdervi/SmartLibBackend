package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.entity.CardOperationStatus;
import org.example.smartlibrary.cardgateway.codec.ChipState;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Result of ISSUE_CARD (or of its reconciliation). {@code puk} is present only for the ADMIN who issued the card:
 * on the first success ({@code pukDelivery=FIRST}) and, within the replay window, on a retry with the same
 * idempotency key or a successful reconciliation ({@code REPLAY}); otherwise null ({@code UNAVAILABLE} / {@code NONE}).
 * The response carries {@code Cache-Control: no-store}. toString is redacted.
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
        String puk,
        PukDelivery pukDelivery,
        List<String> truncatedFields,
        boolean replayed,
        Chip chip) {

    public enum PukDelivery {
        /** Shown for the first time; the client must display it to the student now. */
        FIRST,
        /** Shown again from the in-memory replay window (lost response / reconciliation). */
        REPLAY,
        /** The card holds a PUK but the backend no longer has it (window over, restart, other ADMIN). */
        UNAVAILABLE,
        /** The card was not issued, so there is no PUK. */
        NONE
    }

    /** GET_STATUS read on the card in the same exclusive unit; null when it could not be read. */
    public record Chip(ChipState appletState, int pinTriesLeft, int pukTriesLeft, Instant readAt) {
    }

    @Override
    public String toString() {
        return "IssueCardResponse[operationId=" + operationId + ", operationStatus=" + operationStatus
                + ", cardId=" + cardId + ", cardUid=" + cardUid + ", puk=***, pukDelivery=" + pukDelivery + "]";
    }
}
