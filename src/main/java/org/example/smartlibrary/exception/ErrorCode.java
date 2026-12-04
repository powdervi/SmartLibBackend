package org.example.smartlibrary.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Every error the API can return. The enum name is the stable {@code error.code} sent to clients.
 * 400 = malformed input, 401 = not authenticated, 403 = authenticated but not allowed,
 * 404 = missing resource, 409 = conflicts with existing data, 422 = well-formed but violates a business rule.
 */
@Getter
public enum ErrorCode {
    // Generic
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Request validation failed"),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "Malformed request"),
    INVALID_SORT(HttpStatus.BAD_REQUEST, "Invalid sort parameter"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method not allowed"),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Content-Type for this endpoint"),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "The requested response type is not available"),
    DATA_CONFLICT(HttpStatus.CONFLICT, "Request conflicts with existing data"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error"),

    // Authentication / authorization
    AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "Authentication is required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid username or password"),
    ACCOUNT_LOCKED(HttpStatus.UNAUTHORIZED, "Account is locked"),
    ACCOUNT_DISABLED(HttpStatus.UNAUTHORIZED, "Account is disabled"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "You do not have permission to access this resource"),

    // Users
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found"),
    USERNAME_ALREADY_EXISTS(HttpStatus.CONFLICT, "Username already exists"),
    PASSWORD_TOO_LONG(HttpStatus.BAD_REQUEST, "Password must not exceed 72 bytes when UTF-8 encoded"),
    STUDENT_ACCOUNT_REQUIRES_PROFILE(HttpStatus.UNPROCESSABLE_CONTENT, "A STUDENT account must be linked to a student profile"),
    ADMIN_ACCOUNT_CANNOT_HAVE_PROFILE(HttpStatus.UNPROCESSABLE_CONTENT, "An ADMIN account cannot be linked to a student profile"),
    CANNOT_CHANGE_OWN_STATUS(HttpStatus.UNPROCESSABLE_CONTENT, "Administrators cannot change the status of their own account"),

    // Students
    STUDENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Student not found"),
    STUDENT_PROFILE_NOT_FOUND(HttpStatus.NOT_FOUND, "No student profile is linked to this account"),
    STUDENT_CODE_ALREADY_EXISTS(HttpStatus.CONFLICT, "Student code already exists"),
    STUDENT_ALREADY_LINKED(HttpStatus.CONFLICT, "Student profile is already linked to an account"),

    // Cards
    CARD_NOT_FOUND(HttpStatus.NOT_FOUND, "Card not found"),

    // Card issue + operation journal (docs/contracts/REST_API_CONTRACT_M2_APPROVED.md v1.0)
    STUDENT_ALREADY_HAS_CARD(HttpStatus.CONFLICT, "Student already has a current card (pending, issued or unknown)"),
    CARD_NOT_BLANK(HttpStatus.CONFLICT, "The card in the reader is not blank"),
    CARD_PROFILE_NOT_ENCODABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Student data cannot be written to the card"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "Idempotency key was already used for a different request"),
    CARD_OPERATION_NOT_FOUND(HttpStatus.NOT_FOUND, "Card operation not found"),
    CARD_OPERATION_IN_PROGRESS(HttpStatus.CONFLICT, "This card operation is still in progress"),
    CARD_OPERATION_FAILED(HttpStatus.UNPROCESSABLE_CONTENT,
            "The card operation failed and was not applied; use a new idempotency key to try again"),
    CARD_OPERATION_UNKNOWN(HttpStatus.BAD_GATEWAY,
            "The card may or may not have applied the operation; reconcile it before trying again"),

    // Card PIN session (contract M2 v1.0)
    CARD_NOT_ISSUED(HttpStatus.CONFLICT, "The card has not been issued"),
    CARD_PIN_INCORRECT(HttpStatus.UNPROCESSABLE_CONTENT, "Incorrect PIN"),
    CARD_PIN_BLOCKED(HttpStatus.CONFLICT, "The card PIN is blocked; it must be unblocked with the PUK"),
    CARD_DESTROYED(HttpStatus.CONFLICT, "The card is destroyed (PUK tries exhausted)"),
    CARD_PIN_NOT_VERIFIED(HttpStatus.CONFLICT, "Verify the card PIN in this card session first"),
    // Card PIN change (M3-PIN)
    CARD_NOT_REGISTERED(HttpStatus.CONFLICT, "The card in the reader has no record in the library database"),
    CARD_NOT_ACTIVE(HttpStatus.CONFLICT, "The card is not an issued, active card in the library records"),
    CARD_PIN_CHANGE_UNKNOWN(HttpStatus.BAD_GATEWAY,
            "The card may or may not have changed the PIN (no response); do not retry automatically"),
    // M3: UNBLOCK, SET_INFO, SET_PHOTO, GET_PHOTO
    CARD_PUK_INCORRECT(HttpStatus.UNPROCESSABLE_CONTENT, "Incorrect PUK"),
    CARD_PHOTO_INVALID(HttpStatus.UNPROCESSABLE_CONTENT, "The photo must be a JPEG of 1..3072 bytes"),
    CARD_PHOTO_NOT_FOUND(HttpStatus.NOT_FOUND, "The card has no complete photo"),
    CARD_WRITE_UNKNOWN(HttpStatus.BAD_GATEWAY,
            "The card may or may not have applied the write (no response); do not retry automatically"),
    CARD_WRITE_VERIFY_FAILED(HttpStatus.BAD_GATEWAY,
            "The card accepted the write but reading it back does not match; check the card before retrying"),

    // Card reader / applet (CardGateway)
    CARD_READER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Card reader is not available"),
    CARD_READER_NOT_FOUND(HttpStatus.NOT_FOUND, "Card reader not found"),
    CARD_SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "Card session not found or expired"),
    CARD_MISMATCH(HttpStatus.CONFLICT, "The card in the reader is not the expected card"),
    CARD_NOT_PRESENT(HttpStatus.CONFLICT, "No card in the reader"),
    CARD_READER_BUSY(HttpStatus.CONFLICT, "Card reader is busy, try again"),
    CARD_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "Card did not respond in time"),
    CARD_COMMUNICATION_FAILED(HttpStatus.BAD_GATEWAY, "Communication with the card failed"),
    CARD_APPLET_NOT_FOUND(HttpStatus.BAD_GATEWAY, "Library applet is not installed on the card"),
    CARD_COMMAND_REJECTED(HttpStatus.BAD_GATEWAY, "Card rejected the command"),
    CARD_RESPONSE_INVALID(HttpStatus.BAD_GATEWAY, "Card returned an invalid response");

    private final HttpStatus httpStatus;
    private final String defaultMessage;

    ErrorCode(HttpStatus httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }
}
