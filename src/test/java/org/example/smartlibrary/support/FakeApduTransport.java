package org.example.smartlibrary.support;

import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;
import java.util.function.Supplier;

/**
 * TEST DOUBLE ONLY. Replays scripted responses and records what was sent. Passing tests with this
 * transport proves the gateway logic, NOT integration with the Java Card simulator.
 */
public class FakeApduTransport implements ApduTransport {

    private final Deque<Supplier<ResponseApdu>> script = new ArrayDeque<>();
    private final List<String> sentHex = new ArrayList<>();
    private RuntimeException openFailure;
    private int openSessions;
    private int closedSessions;

    public FakeApduTransport respond(String responseHex) {
        script.add(() -> ResponseApdu.fromBytes(HexFormat.of().parseHex(responseHex.replace(" ", ""))));
        return this;
    }

    public FakeApduTransport failTransmit(CardTransportException failure) {
        script.add(() -> {
            throw failure;
        });
        return this;
    }

    public FakeApduTransport failOpen(RuntimeException failure) {
        this.openFailure = failure;
        return this;
    }

    public List<String> sentHex() {
        return sentHex;
    }

    public boolean allSessionsClosed() {
        return openSessions == closedSessions;
    }

    public void reset() {
        script.clear();
        sentHex.clear();
        openFailure = null;
        openSessions = 0;
        closedSessions = 0;
    }

    @Override
    public List<ReaderInfo> readers() {
        return List.of(new ReaderInfo("Fake Reader", true, true));
    }

    public int openSessionCount() {
        return openSessions - closedSessions;
    }

    @Override
    public ApduSession openSession() {
        if (openFailure != null) {
            throw openFailure;
        }
        if (openSessions != closedSessions) {
            throw CardTransportException.notSent(Reason.READER_BUSY, "fake reader already has a session");
        }
        openSessions++;
        return new ApduSession() {
            @Override
            public ResponseApdu transmit(CommandApdu command) {
                sentHex.add(HexFormat.of().withUpperCase().formatHex(command.toBytes()));
                if (script.isEmpty()) {
                    throw new AssertionError("Unexpected APDU " + command);
                }
                return script.poll().get();
            }

            @Override
            public String readerName() {
                return "Fake Reader";
            }

            private boolean closed;

            @Override
            public void close() {
                if (!closed) {
                    closed = true;
                    closedSessions++;
                }
            }
        };
    }
}
