package org.example.smartlibrary.exception;

import lombok.Getter;

/** Thrown by services for any expected failure; translated to an HTTP response by {@link GlobalExceptionHandler}. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage());
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
