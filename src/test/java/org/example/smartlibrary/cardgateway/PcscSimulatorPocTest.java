package org.example.smartlibrary.cardgateway;

import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.service.CardGateway;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.example.smartlibrary.cardgateway.transport.PcscApduTransport;
import org.example.smartlibrary.cardgateway.transport.PcscProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.smartcardio.TerminalFactory;
import java.time.Duration;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * REAL simulator test: SELECT → GET_STATUS through PC/SC against the JCIDE simulator, with the session
 * used from a different thread than the one that opened it (as HTTP requests do).
 * Skipped unless SMARTLIB_PCSC_IT=true (JCIDE: Enable PCSC Interface + Run LibraryApplet first).
 * Read-only: does not change the card. Prints command/response hex for the PoC report
 * (never for sensitive commands; this test sends none).
 */
@EnabledIfEnvironmentVariable(named = "SMARTLIB_PCSC_IT", matches = "true")
class PcscSimulatorPocTest {

    @Test
    void selectAndGetStatusOnSimulator() throws Exception {
        String reader = System.getenv().getOrDefault("SMARTLIB_PCSC_READER", "JAVACOS Virtual Contact Reader 0");
        var transport = new PcscApduTransport(
                new PcscProperties(true, reader, Duration.ofSeconds(10), Duration.ofSeconds(5)), TerminalFactory.getDefault());
        CardGateway gateway = new CardGateway();

        ApduSession session = traced(transport.openSession());
        try {
            session.exclusive(() -> {
                gateway.selectApplet(session);
                return null;
            });
            ChipStatus[] second = new ChipStatus[1];
            Throwable[] failure = new Throwable[1];
            Thread otherRequest = new Thread(() -> {
                try {
                    second[0] = session.exclusive(() -> gateway.readStatus(session));
                } catch (Throwable t) {
                    failure[0] = t;
                }
            }, "other-request");
            otherRequest.start();
            otherRequest.join();

            assertThat(failure[0]).isNull();
            System.out.println("PoC reader=" + session.readerName() + " status=" + second[0]);
            assertThat(second[0]).isNotNull();
            assertThat(second[0].cardUid()).hasSize(16);
        } finally {
            session.close();
        }
    }

    private static ApduSession traced(ApduSession inner) {
        HexFormat hex = HexFormat.of().withUpperCase();
        return new ApduSession() {
            @Override
            public <T> T exclusive(java.util.function.Supplier<T> work) {
                return inner.exclusive(work);
            }

            @Override
            public ResponseApdu transmit(CommandApdu command) {
                String c = command.sensitive() ? "<sensitive>" : hex.formatHex(command.toBytes());
                ResponseApdu r = inner.transmit(command);
                System.out.println("PoC [" + Thread.currentThread().getName() + "] C-APDU " + c
                        + " -> R-APDU " + hex.formatHex(r.data()) + r.swHex() + " (data " + r.dataLength()
                        + " B, SW=" + r.swHex() + ")");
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
}
