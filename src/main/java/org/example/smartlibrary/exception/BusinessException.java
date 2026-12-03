package org.example.smartlibrary.exception;

import lombok.Getter;

import java.util.Map;

/** Thrown by services for any expected failure; translated to an HTTP response by {@link GlobalExceptionHandler}. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    /** Typed values returned in {@code error.details}; never secrets. */
    private final Map<String, Object> details;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage());
    }

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, Map.of());
    }

    public BusinessException(ErrorCode errorCode, String message, Map<String, Object> details) {
        super(message);
        this.errorCode = errorCode;
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }
}
