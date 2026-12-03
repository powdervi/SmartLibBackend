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
    private RuntimeException beginFailure;
    private final List<String> exclusiveLog = new ArrayList<>();
    private boolean exclusiveHeld;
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

    /** Makes the next {@code beginExclusive} fail (e.g. card reset by another program between requests). */
    public FakeApduTransport failBeginExclusive(RuntimeException failure) {
        this.beginFailure = failure;
        return this;
    }

    /** "BEGIN", "END" and "APDU" entries in order: shows exactly which APDUs ran inside which exclusive unit. */
    public List<String> exclusiveLog() {
        return exclusiveLog;
    }

    /** True while a unit of work holds (simulated) PC/SC exclusive access. */
    public boolean exclusiveHeld() {
        return exclusiveHeld;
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
        beginFailure = null;
        exclusiveLog.clear();
        exclusiveHeld = false;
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
            public <T> T exclusive(Supplier<T> work) {
                if (closed) {
                    throw CardTransportException.notSent(Reason.IO_ERROR, "fake session closed");
                }
                if (beginFailure != null) {
                    RuntimeException failure = beginFailure;
                    beginFailure = null;
                    throw failure;
                }
                exclusiveHeld = true;
                exclusiveLog.add("BEGIN");
                try {
                    return work.get();
                } finally {
                    exclusiveHeld = false;
                    exclusiveLog.add("END");
                }
            }

            @Override
            public ResponseApdu transmit(CommandApdu command) {
                if (!exclusiveHeld) {
                    throw new AssertionError("APDU sent outside an exclusive unit: " + command);
                }
                exclusiveLog.add("APDU");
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
