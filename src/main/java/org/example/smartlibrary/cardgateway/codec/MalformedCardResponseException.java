package org.example.smartlibrary.cardgateway.codec;

/** The card answered 9000 but the data does not match the Contract layout. */
public class MalformedCardResponseException extends RuntimeException {

    public MalformedCardResponseException(String command, int expectedLength, int actualLength) {
        super(command + " response must be " + expectedLength + " bytes, got " + actualLength);
    }

    /** {@code reason} must not contain the response data (it can be personal data). */
    public MalformedCardResponseException(String command, String reason) {
        super(command + " response is invalid: " + reason);
    }
}
