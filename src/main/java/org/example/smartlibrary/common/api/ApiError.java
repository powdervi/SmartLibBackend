package org.example.smartlibrary.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Machine-readable error. {@code code} is a stable identifier Android can switch on;
 * {@code message} is for humans; {@code requestId} correlates with server logs.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(String code, String message, String requestId, List<FieldViolation> fieldErrors) {
}
