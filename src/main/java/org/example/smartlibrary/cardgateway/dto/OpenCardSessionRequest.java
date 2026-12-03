package org.example.smartlibrary.cardgateway.dto;

import jakarta.validation.constraints.Positive;

/**
 * Both fields optional. {@code readerName} must be the configured reader if given (one reader today);
 * {@code cardId} (MySQL PK) makes the backend refuse the session unless the chip's CardID matches it.
 */
public record OpenCardSessionRequest(String readerName, @Positive Long cardId) {
}
