package org.example.smartlibrary.card.issue;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/cards/operations/{operationId}/reconcile}: read GET_STATUS through {@code sessionId} and settle an
 * UNKNOWN issue. Only evidence on the chip settles it (M2-D10): there is no "trust me, same card" flag.
 */
public record ReconcileIssueRequest(@NotBlank @Size(max = 64) String sessionId) {
}
