package org.example.smartlibrary.cardgateway.transport;

import java.util.List;

/**
 * Physical/virtual link to a card. Implementations: {@link PcscApduTransport} (javax.smartcardio,
 * verified against the JCIDE "JAVACOS Virtual Contact Reader") and test fakes.
 * Knows nothing about the Smart Library applet or business rules.
 */
public interface ApduTransport {

    /**
     * Connects to the card and returns an exclusive session; at most one session per reader exists at a time.
     * The session may outlive the calling HTTP request and be used/closed from other threads.
     *
     * @throws CardTransportException with {@link CardTransportException.Delivery#NOT_SENT}
     */
    ApduSession openSession();

    /** Readers visible to this transport (diagnostics). Never sends an APDU. */
    List<ReaderInfo> readers();

    /**
     * @param configured true for the reader this backend opens sessions on
     */
    record ReaderInfo(String name, boolean cardPresent, boolean configured) {
    }
}
