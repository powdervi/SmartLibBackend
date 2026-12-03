package org.example.smartlibrary.cardgateway.transport;

import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;

/**
 * One connection to one card. Closing it resets the card, which ends any PIN session on the applet.
 * Callers must not transmit concurrently on one session (CardSessionManager serialises access);
 * any thread may call {@link #close()}.
 */
public interface ApduSession extends AutoCloseable {

    /**
     * Sends a command and waits for the response.
     *
     * @throws CardTransportException {@code NOT_SENT} if the command certainly never left the host,
     *                                {@code POSSIBLY_DELIVERED} if it may have reached the card
     *                                (I/O error or timeout after sending): the card state is then unknown.
     */
    ResponseApdu transmit(CommandApdu command);

    /** Identifier of the reader this session is bound to (for logs and diagnostics). */
    String readerName();

    /** Idempotent. */
    @Override
    void close();
}
