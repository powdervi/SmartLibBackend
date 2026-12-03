package org.example.smartlibrary.cardgateway.transport;

import lombok.Getter;

/**
 * Failure below the APDU level (no status word received).
 *
 * <p>{@link Delivery} is what lets callers apply the Contract rule "connection lost after a write
 * command may have been sent ⇒ UNKNOWN, never retry blindly".
 */
@Getter
public class CardTransportException extends RuntimeException {

    public enum Delivery {
        /** The command was never transmitted; the card state is unchanged and a retry is safe. */
        NOT_SENT,
        /** The command may have reached the card; for a write command the outcome is UNKNOWN. */
        POSSIBLY_DELIVERED
    }

    public enum Reason {
        TRANSPORT_DISABLED,
        READER_NOT_FOUND,
        CARD_NOT_PRESENT,
        READER_BUSY,
        CONNECT_FAILED,
        IO_ERROR,
        TIMEOUT
    }

    private final Reason reason;
    private final Delivery delivery;

    public CardTransportException(Reason reason, Delivery delivery, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
        this.delivery = delivery;
    }

    public static CardTransportException notSent(Reason reason, String message) {
        return new CardTransportException(reason, Delivery.NOT_SENT, message, null);
    }
}
