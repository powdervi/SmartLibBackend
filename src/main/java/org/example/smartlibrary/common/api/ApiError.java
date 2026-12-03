package org.example.smartlibrary.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Machine-readable error. {@code code} is a stable identifier Android can switch on;
 * {@code message} is for humans; {@code requestId} correlates with server logs.
 * {@code details} carries a few typed values some errors need (e.g. {@code pinTriesLeft},
 * {@code operationId}); it never contains secrets and is omitted when empty.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(String code, String message, String requestId, List<FieldViolation> fieldErrors,
                       Map<String, Object> details) {

    public ApiError(String code, String message, String requestId, List<FieldViolation> fieldErrors) {
        this(code, message, requestId, fieldErrors, Map.of());
    }
}
