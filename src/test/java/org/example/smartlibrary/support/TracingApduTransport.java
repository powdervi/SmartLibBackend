package org.example.smartlibrary.support;

import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;

import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Test-only decorator around a REAL transport: records and prints command/response hex for the report.
 * Sensitive commands (PIN/PUK) are recorded as {@code <sensitive>}, never as bytes.
 */
public class TracingApduTransport implements ApduTransport {

    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private final ApduTransport real;
    private final List<String> exchanges = new CopyOnWriteArrayList<>();

    public TracingApduTransport(ApduTransport real) {
        this.real = real;
    }

    /** "C-APDU -> R-APDU" lines in the order they happened. */
    public List<String> exchanges() {
        return List.copyOf(exchanges);
    }

    public void clear() {
        exchanges.clear();
    }

    @Override
    public ApduSession openSession() {
        ApduSession inner = real.openSession();
        return new ApduSession() {
            @Override
            public <T> T exclusive(java.util.function.Supplier<T> work) {
                return inner.exclusive(work);
            }

            @Override
            public ResponseApdu transmit(CommandApdu command) {
                String c = command.sensitive() ? "<sensitive>" : HEX.formatHex(command.toBytes());
                ResponseApdu r = inner.transmit(command);
                String line = c + " -> " + HEX.formatHex(r.data()) + r.swHex();
                exchanges.add(line);
                System.out.println("APDU [" + Thread.currentThread().getName() + "] " + line);
                return r;
            }

            @Override
            public String readerName() {
                return inner.readerName();
            }

            @Override
            public void close() {
                inner.close();
            }
        };
    }

    @Override
    public List<ReaderInfo> readers() {
        return real.readers();
    }
}
