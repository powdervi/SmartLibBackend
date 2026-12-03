package org.example.smartlibrary.exception;

import org.example.smartlibrary.common.api.ApiError;
import org.example.smartlibrary.common.api.ApiResponse;
import org.example.smartlibrary.common.api.FieldViolation;
import org.example.smartlibrary.common.web.RequestIdFilter;
import org.springframework.http.ResponseEntity;

import java.util.List;

/** Single place that turns an {@link ErrorCode} into the response body, shared by MVC and security handlers. */
public final class ErrorResponses {

    private ErrorResponses() {
    }

    public static ApiResponse<Void> body(ErrorCode code, String message, List<FieldViolation> fieldErrors) {
        return ApiResponse.failure(new ApiError(code.name(), message, RequestIdFilter.current(), fieldErrors));
    }

    public static ResponseEntity<ApiResponse<Void>> entity(ErrorCode code) {
        return entity(code, code.getDefaultMessage(), List.of());
    }

    public static ResponseEntity<ApiResponse<Void>> entity(ErrorCode code, String message) {
        return entity(code, message, List.of());
    }

    public static ResponseEntity<ApiResponse<Void>> entity(ErrorCode code, String message, List<FieldViolation> fieldErrors) {
        return ResponseEntity.status(code.getHttpStatus()).body(body(code, message, fieldErrors));
    }
}
