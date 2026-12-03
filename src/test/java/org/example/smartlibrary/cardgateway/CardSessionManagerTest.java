package org.example.smartlibrary.cardgateway;

import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.session.CardSessionProperties;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Delivery;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;
import org.example.smartlibrary.cardgateway.transport.PcscProperties;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.support.FakeApduTransport;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CardSessionManagerTest {

    private final FakeApduTransport transport = new FakeApduTransport();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T08:00:00Z"));
    private final CardSessionManager manager = new CardSessionManager(transport,
            new CardSessionProperties(Duration.ofMinutes(2)),
            new PcscProperties(true, "Fake Reader", Duration.ofSeconds(1), Duration.ofMillis(50)), clock);

    @Test
    void sessionSurvivesAcrossCalls_untilClosed() {
        transport.respond("9000").respond("9000");
        String id = manager.open("admin");

        manager.use(id, "admin", (apdu, view) -> apdu.transmit(org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus()));
        manager.use(id, "admin", (apdu, view) -> apdu.transmit(org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus()));
        assertThat(transport.openSessionCount()).isEqualTo(1);

        manager.close(id, "admin");
        assertThat(transport.allSessionsClosed()).isTrue();
        assertThatThrownBy(() -> manager.close(id, "admin")).isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(ErrorCode.CARD_SESSION_NOT_FOUND);
    }

    @Test
    void transportFailure_invalidatesSession_soItIsNeverReused() {
        transport.failTransmit(new CardTransportException(Reason.TIMEOUT, Delivery.POSSIBLY_DELIVERED, "t", null));
        String id = manager.open("admin");

        assertThatThrownBy(() -> manager.use(id, "admin", (apdu, view) -> apdu.transmit(
                org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus())))
                .isInstanceOf(CardTransportException.class);
        assertThat(transport.allSessionsClosed()).isTrue();
        assertThatThrownBy(() -> manager.use(id, "admin", (apdu, view) -> null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void idleSession_isClosedBySweep_activeOneIsKept() {
        String id = manager.open("admin");
        clock.advance(Duration.ofSeconds(119));
        manager.closeIdleSessions();
        assertThat(transport.openSessionCount()).isEqualTo(1);

        clock.advance(Duration.ofSeconds(2));
        manager.closeIdleSessions();
        assertThat(transport.allSessionsClosed()).isTrue();
        assertThatThrownBy(() -> manager.readerName(id, "admin")).isInstanceOf(BusinessException.class);
    }

    @Test
    void secondSessionOnSameReader_isRefusedWhileFirstIsOpen() {
        manager.open("admin");
        assertThatThrownBy(() -> manager.open("other"))
                .isInstanceOf(CardTransportException.class)
                .extracting(ex -> ((CardTransportException) ex).getReason()).isEqualTo(Reason.READER_BUSY);
    }

    @Test
    void concurrentUseOfOneSession_isRejectedAsBusy() throws Exception {
        String id = manager.open("admin");
        AtomicReference<Throwable> second = new AtomicReference<>();
        manager.use(id, "admin", (apdu, view) -> {
            Thread other = new Thread(() -> {
                try {
                    manager.use(id, "admin", (a, v) -> null);
                } catch (Throwable ex) {
                    second.set(ex);
                }
            });
            other.start();
            try {
                other.join();
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
            return null;
        });
        assertThat(second.get()).isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(ErrorCode.CARD_READER_BUSY);
    }

    @Test
    void anotherPrincipal_cannotUseOrCloseTheSession_andItLooksMissing() {
        transport.respond("9000");
        String id = manager.open("admin-a");

        assertNotFound(() -> manager.use(id, "admin-b", (apdu, view) -> apdu.transmit(
                org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus())));
        assertNotFound(() -> manager.close(id, "admin-b"));
        assertNotFound(() -> manager.readerName(id, "admin-b"));
        assertNotFound(() -> manager.idleExpiresAt(id, "admin-b"));
        // Nothing reached the card and the owner's session is untouched.
        assertThat(transport.sentHex()).isEmpty();
        assertThat(transport.openSessionCount()).isEqualTo(1);
        assertThat(transport.allSessionsClosed()).isFalse();

        manager.use(id, "admin-a", (apdu, view) -> apdu.transmit(
                org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus()));
        manager.close(id, "admin-a");
        assertThat(transport.allSessionsClosed()).isTrue();
    }

    @Test
    void foreignAccessDoesNotKeepAnIdleSessionAlive() {
        String id = manager.open("admin-a");
        clock.advance(Duration.ofSeconds(100));
        assertNotFound(() -> manager.use(id, "admin-b", (apdu, view) -> null));

        clock.advance(Duration.ofSeconds(21));
        manager.closeIdleSessions();
        assertThat(transport.allSessionsClosed()).isTrue();
        // The reader is free again for anyone.
        manager.open("admin-b");
    }

    @Test
    void blankPrincipal_isRejected() {
        assertThatThrownBy(() -> manager.open(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(transport.openSessionCount()).isZero();
    }

    @Test
    void eachUse_isOneExclusiveUnit_andNothingIsHeldBetweenRequests() {
        transport.respond("9000").respond("01 03 05 0A1B2C3D4E5F6071 9000").respond("01 03 05 0A1B2C3D4E5F6071 9000");
        String id = manager.open("admin");
        assertThat(transport.exclusiveLog()).as("opening only connects").isEmpty();

        // One request = SELECT + GET_STATUS in a single unit (like POST /card-sessions).
        manager.use(id, "admin", (apdu, view) -> {
            assertThat(transport.exclusiveHeld()).isTrue();
            apdu.transmit(org.example.smartlibrary.cardgateway.codec.LibraryApdus.selectApplet());
            return apdu.transmit(org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus());
        });
        assertThat(transport.exclusiveHeld()).as("released while the user thinks").isFalse();

        clock.advance(Duration.ofSeconds(90));   // user waits; nothing is held
        manager.use(id, "admin", (apdu, view) -> apdu.transmit(
                org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus()));

        assertThat(transport.exclusiveLog()).containsExactly("BEGIN", "APDU", "APDU", "END", "BEGIN", "APDU", "END");
        assertThat(transport.openSessionCount()).as("same card handle, no reset between requests").isEqualTo(1);
        assertThat(transport.exclusiveHeld()).isFalse();
    }

    @Test
    void businessFailureInsideAUnit_stillEndsExclusive_andKeepsTheSession() {
        String id = manager.open("admin");
        assertThatThrownBy(() -> manager.use(id, "admin", (apdu, view) -> {
            throw new BusinessException(ErrorCode.CARD_MISMATCH);
        })).isInstanceOf(BusinessException.class);

        assertThat(transport.exclusiveLog()).containsExactly("BEGIN", "END");
        assertThat(transport.exclusiveHeld()).isFalse();
        assertThat(transport.openSessionCount()).isEqualTo(1);
    }

    @Test
    void cardResetByAnotherProgramBetweenRequests_invalidatesTheSession_withoutSendingAnything() {
        String id = manager.open("admin");
        transport.failBeginExclusive(new CardTransportException(Reason.IO_ERROR, Delivery.NOT_SENT,
                "Cannot obtain exclusive access to the card (SCARD_W_RESET_CARD)", null));

        assertThatThrownBy(() -> manager.use(id, "admin", (apdu, view) -> apdu.transmit(
                org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus())))
                .isInstanceOf(CardTransportException.class)
                .extracting(ex -> ((CardTransportException) ex).getDelivery()).isEqualTo(Delivery.NOT_SENT);

        assertThat(transport.sentHex()).isEmpty();
        assertThat(transport.allSessionsClosed()).as("PIN state is gone with the reset: never reuse").isTrue();
        assertNotFound(() -> manager.use(id, "admin", (apdu, view) -> null));
        manager.open("admin");   // reader free again
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(ErrorCode.CARD_SESSION_NOT_FOUND);
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
