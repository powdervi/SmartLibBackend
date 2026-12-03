package org.example.smartlibrary.cardgateway.transport;

import org.example.smartlibrary.cardgateway.codec.LibraryApdus;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Delivery;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CardTerminals;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import javax.smartcardio.TerminalFactory;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Exclusive-access lifecycle of {@link PcscApduTransport} against mocked {@code javax.smartcardio} objects.
 * Proves call order and threading only; the behaviour against the JCIDE simulator is covered by the
 * opt-in simulator tests (SMARTLIB_PCSC_IT=true).
 */
class PcscApduTransportTest {

    private static final String READER = "JAVACOS Virtual Contact Reader 0";
    private static final byte[] STATUS = HexFormat.of().parseHex("0003050000000000000000" + "9000");

    private final Card card = mock(Card.class);
    private final CardChannel channel = mock(CardChannel.class);
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private PcscApduTransport transport;

    /** SunPCSC's own exception type is internal; the transport recognises it by simple name. */
    static final class PCSCException extends Exception {
        PCSCException(String code) {
            super(code);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        TerminalFactory factory = mock(TerminalFactory.class);
        CardTerminals terminals = mock(CardTerminals.class);
        CardTerminal terminal = mock(CardTerminal.class);
        when(factory.terminals()).thenReturn(terminals);
        when(terminals.getTerminal(READER)).thenReturn(terminal);
        when(terminal.isCardPresent()).thenReturn(true);
        when(terminal.connect("*")).thenAnswer(inv -> record("connect", card));
        when(card.getBasicChannel()).thenReturn(channel);
        doAnswer(inv -> record("begin", null)).when(card).beginExclusive();
        doAnswer(inv -> record("end", null)).when(card).endExclusive();
        doAnswer(inv -> record("disconnect(" + inv.getArgument(0) + ")", null)).when(card).disconnect(anyBoolean());
        when(channel.transmit(any(CommandAPDU.class))).thenAnswer(inv -> record("transmit", new ResponseAPDU(STATUS)));
        transport = new PcscApduTransport(new PcscProperties(true, READER, Duration.ofSeconds(2), Duration.ofMillis(100)), factory);
    }

    private <T> T record(String call, T result) {
        calls.add(call + "@" + Thread.currentThread().getName());
        return result;
    }

    @Test
    void openingConnectsWithoutExclusiveAccess_andEachUnitBeginsAndEndsIt_onTheIoThread() throws Exception {
        ApduSession session = transport.openSession();
        assertThat(calls).containsExactly("connect@pcsc-io");

        session.exclusive(() -> {
            session.transmit(LibraryApdus.selectApplet());
            return session.transmit(LibraryApdus.getStatus());
        });
        session.exclusive(() -> session.transmit(LibraryApdus.getStatus()));

        assertThat(calls).containsExactly("connect@pcsc-io",
                "begin@pcsc-io", "transmit@pcsc-io", "transmit@pcsc-io", "end@pcsc-io",
                "begin@pcsc-io", "transmit@pcsc-io", "end@pcsc-io");
        verify(card, never()).disconnect(anyBoolean());   // no reset between units: PIN session survives

        session.close();
        InOrder order = inOrder(card);
        order.verify(card).disconnect(true);
        assertThat(calls.get(calls.size() - 1)).isEqualTo("disconnect(true)@pcsc-io");
    }

    @Test
    void transmitOutsideAUnit_isAProgrammingError() throws Exception {
        ApduSession session = transport.openSession();
        assertThatThrownBy(() -> session.transmit(LibraryApdus.getStatus())).isInstanceOf(IllegalStateException.class);
        verify(channel, never()).transmit(any(CommandAPDU.class));
        session.close();
    }

    @Test
    void cardResetBeforeAUnit_failsNotSent_withThePcscCode_andSendsNothing() throws Exception {
        doThrow(new CardException("beginExclusive() failed", new PCSCException("SCARD_W_RESET_CARD")))
                .when(card).beginExclusive();
        ApduSession session = transport.openSession();

        assertThatThrownBy(() -> session.exclusive(() -> session.transmit(LibraryApdus.getStatus())))
                .isInstanceOfSatisfying(CardTransportException.class, ex -> {
                    assertThat(ex.getReason()).isEqualTo(Reason.IO_ERROR);
                    assertThat(ex.getDelivery()).isEqualTo(Delivery.NOT_SENT);
                    assertThat(ex.getMessage()).contains("SCARD_W_RESET_CARD");
                });
        verify(channel, never()).transmit(any(CommandAPDU.class));
        session.close();
    }

    @Test
    void transmitFailingWithReset_isPossiblyDelivered_withThePcscCode() throws Exception {
        when(channel.transmit(any(CommandAPDU.class)))
                .thenThrow(new CardException("transmit() failed", new PCSCException("SCARD_W_RESET_CARD")));
        ApduSession session = transport.openSession();

        assertThatThrownBy(() -> session.exclusive(() -> session.transmit(LibraryApdus.getStatus())))
                .isInstanceOfSatisfying(CardTransportException.class, ex -> {
                    assertThat(ex.getDelivery()).isEqualTo(Delivery.POSSIBLY_DELIVERED);
                    assertThat(ex.getMessage()).contains("SCARD_W_RESET_CARD");
                });
        session.close();   // what CardSessionManager does after a transport failure
        assertThat(calls).contains("disconnect(true)@pcsc-io");
        transport.openSession().close();   // reader permit was released
    }

    @Test
    void endExclusiveFailure_closesTheSession_butKeepsTheResultOfTheUnit() throws Exception {
        doThrow(new CardException("endExclusive() failed", new PCSCException("SCARD_E_INVALID_HANDLE")))
                .when(card).endExclusive();
        ApduSession session = transport.openSession();

        var response = session.exclusive(() -> session.transmit(LibraryApdus.getStatus()));

        assertThat(response).isNotNull();
        assertThat(calls).contains("disconnect(true)@pcsc-io");
        assertThatThrownBy(() -> session.exclusive(() -> null))
                .isInstanceOfSatisfying(CardTransportException.class,
                        ex -> assertThat(ex.getDelivery()).isEqualTo(Delivery.NOT_SENT));
        transport.openSession().close();   // reader permit was released
    }

    @Test
    void secondBackendSession_isRefusedWhileTheFirstHoldsTheReaderLease() {
        ApduSession first = transport.openSession();
        assertThatThrownBy(transport::openSession).isInstanceOfSatisfying(CardTransportException.class,
                ex -> assertThat(ex.getReason()).isEqualTo(Reason.READER_BUSY));
        first.close();
        transport.openSession().close();
    }

    @Test
    void pcscCode_readsTheSunPcscErrorName() {
        assertThat(PcscApduTransport.pcscCode(new CardException("x", new PCSCException("SCARD_W_RESET_CARD"))))
                .isEqualTo("SCARD_W_RESET_CARD");
        assertThat(PcscApduTransport.pcscCode(new CardException("x"))).isEqualTo("CardException");
    }
}
