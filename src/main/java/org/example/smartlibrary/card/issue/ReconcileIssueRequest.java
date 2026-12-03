package org.example.smartlibrary.card.issue;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/cards/operations/{operationId}/reconcile}: read GET_STATUS through {@code sessionId} and settle an
 * UNKNOWN issue. {@code sameCardConfirmed} must be true to record "not applied" from a BLANK card, because every
 * blank card reports CardID 0000000000000000 and the backend cannot tell two blank cards apart.
 */
public record ReconcileIssueRequest(@NotBlank @Size(max = 64) String sessionId, Boolean sameCardConfirmed) {

    public boolean confirmed() {
        return Boolean.TRUE.equals(sameCardConfirmed);
    }
}
