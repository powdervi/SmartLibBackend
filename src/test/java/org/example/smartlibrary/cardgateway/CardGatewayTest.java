package org.example.smartlibrary.cardgateway;

import org.example.smartlibrary.cardgateway.apdu.CardCommandException;
import org.example.smartlibrary.cardgateway.apdu.CardRejection;
import org.example.smartlibrary.cardgateway.codec.ChipState;
import org.example.smartlibrary.cardgateway.service.CardGateway;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.example.smartlibrary.support.FakeApduTransport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Gateway logic against a scripted fake transport (no simulator involved). */
class CardGatewayTest {

    private final FakeApduTransport transport = new FakeApduTransport();
    private final CardGateway gateway = new CardGateway();

    @Test
    void selectThenGetStatus_sendsContractBytes_andDecodes() {
        transport.respond("9000").respond("01 03 05 0A1B2C3D4E5F6071 9000");

        try (ApduSession session = transport.openSession()) {
            session.exclusive(() -> {
                gateway.selectApplet(session);
                var status = gateway.readStatus(session);
                assertThat(status.state()).isEqualTo(ChipState.ACTIVE);
                assertThat(status.cardUid()).isEqualTo("0A1B2C3D4E5F6071");
                return null;
            });
        }
        assertThat(transport.sentHex()).containsExactly("00A4040006F04C49420001", "800400000B");
    }

    @Test
    void selectFailure_isClassified() {
        transport.respond("6A82");

        try (ApduSession session = transport.openSession()) {
            session.exclusive(() -> {
                assertThatThrownBy(() -> gateway.selectApplet(session))
                        .isInstanceOf(CardCommandException.class)
                        .extracting(ex -> ((CardCommandException) ex).getRejection())
                        .isEqualTo(CardRejection.APPLET_NOT_FOUND);
                return null;
            });
        }
    }

    @Test
    void oracleSimulatorVectors_decode() {
        // Real responses recorded by the Applet Agent on Oracle Simulator v26 (APPLET_INTEGRATION_READINESS #5, #9, #89, #100)
        transport.respond("00 03 05 0000000000000000 9000")
                .respond("01 03 05 0102030405060708 9000")
                .respond("02 00 05 0102030405060708 9000")
                .respond("03 03 00 0102030405060708 9000");

        try (ApduSession session = transport.openSession()) {
            session.exclusive(() -> {
                assertThat(gateway.readStatus(session).state()).isEqualTo(ChipState.BLANK);
                assertThat(gateway.readStatus(session).state()).isEqualTo(ChipState.ACTIVE);
                var locked = gateway.readStatus(session);
                assertThat(locked.state()).isEqualTo(ChipState.PIN_BLOCKED);
                assertThat(locked.pinTriesLeft()).isZero();
                var destroyed = gateway.readStatus(session);
                assertThat(destroyed.state()).isEqualTo(ChipState.DESTROYED);
                assertThat(destroyed.pinTriesLeft()).isEqualTo(3);   // state wins over tries (Applet note)
                assertThat(destroyed.pukTriesLeft()).isZero();
                return null;
            });
        }
    }
}
