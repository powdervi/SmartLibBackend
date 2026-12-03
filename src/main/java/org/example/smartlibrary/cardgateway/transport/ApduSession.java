package org.example.smartlibrary.cardgateway.transport;

import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;

import java.util.function.Supplier;

/**
 * One connection to one card, kept open across HTTP requests so that an applet PIN session survives
 * between VERIFY_PIN and the protected commands that follow. Closing it resets the card, which ends any
 * PIN session on the applet.
 *
 * <p>Holding the connection does NOT mean holding exclusive access: every sequence of APDUs that must not
 * be interleaved with another PC/SC client runs inside {@link #exclusive}, which begins exclusive access
 * just before the sequence and ends it right after. Exclusive access must never be held while waiting for
 * a user (Windows resets the card when a PC/SC transaction stays idle for more than about 5 seconds).
 *
 * <p>Callers must not use one session concurrently (CardSessionManager serialises access); any thread may
 * call {@link #close()}.
 */
public interface ApduSession extends AutoCloseable {

    /**
     * Runs {@code work} (which calls {@link #transmit}) as one exclusive unit, then ends exclusive access
     * without resetting the card.
     *
     * @throws CardTransportException {@code NOT_SENT} if exclusive access could not be obtained (another
     *                                process holds the card, or the card was reset/removed since the last
     *                                unit: the session is then unusable); failures inside {@code work}
     *                                propagate unchanged
     */
    <T> T exclusive(Supplier<T> work);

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
