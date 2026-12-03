package org.example.smartlibrary.cardgateway.transport;

import java.util.List;

/** Used when {@code app.card.pcsc.enabled=false}: every call fails fast, nothing is ever sent. */
public class DisabledApduTransport implements ApduTransport {

    @Override
    public ApduSession openSession() {
        throw CardTransportException.notSent(CardTransportException.Reason.TRANSPORT_DISABLED,
                "Card transport is disabled (app.card.pcsc.enabled=false)");
    }

    @Override
    public List<ReaderInfo> readers() {
        return List.of();
    }
}
