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

        manager.use(id, (apdu, view) -> apdu.transmit(org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus()));
        manager.use(id, (apdu, view) -> apdu.transmit(org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus()));
        assertThat(transport.openSessionCount()).isEqualTo(1);

        manager.close(id);
        assertThat(transport.allSessionsClosed()).isTrue();
        assertThatThrownBy(() -> manager.close(id)).isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode()).isEqualTo(ErrorCode.CARD_SESSION_NOT_FOUND);
    }

    @Test
    void transportFailure_invalidatesSession_soItIsNeverReused() {
        transport.failTransmit(new CardTransportException(Reason.TIMEOUT, Delivery.POSSIBLY_DELIVERED, "t", null));
        String id = manager.open("admin");

        assertThatThrownBy(() -> manager.use(id, (apdu, view) -> apdu.transmit(
                org.example.smartlibrary.cardgateway.codec.LibraryApdus.getStatus())))
                .isInstanceOf(CardTransportException.class);
        assertThat(transport.allSessionsClosed()).isTrue();
        assertThatThrownBy(() -> manager.use(id, (apdu, view) -> null))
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
        assertThatThrownBy(() -> manager.readerName(id)).isInstanceOf(BusinessException.class);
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
        manager.use(id, (apdu, view) -> {
            Thread other = new Thread(() -> {
                try {
                    manager.use(id, (a, v) -> null);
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
