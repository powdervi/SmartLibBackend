package org.example.smartlibrary.cardgateway.dto;

import java.time.Instant;

public record CardSessionResponse(
        String sessionId,
        String readerName,
        String connectionStatus,
        Instant idleExpiresAt,
        ChipStatusResponse status
) {
}
