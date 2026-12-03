package org.example.smartlibrary.exception;

import lombok.Getter;
import org.example.smartlibrary.common.api.FieldViolation;

import java.util.List;
import java.util.Map;

/** Thrown by services for any expected failure; translated to an HTTP response by {@link GlobalExceptionHandler}. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    /** Typed values returned in {@code error.details}; never secrets. */
    private final Map<String, Object> details;
    /** Per-field problems returned in {@code error.fieldErrors}; messages never echo the rejected value of a secret. */
    private final List<FieldViolation> fieldErrors;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage());
    }

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, Map.of());
    }

    public BusinessException(ErrorCode errorCode, String message, Map<String, Object> details) {
        this(errorCode, message, details, List.of());
    }

    public BusinessException(ErrorCode errorCode, String message, Map<String, Object> details,
                             List<FieldViolation> fieldErrors) {
        super(message);
        this.errorCode = errorCode;
        this.details = details == null ? Map.of() : Map.copyOf(details);
        this.fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
    }
}
