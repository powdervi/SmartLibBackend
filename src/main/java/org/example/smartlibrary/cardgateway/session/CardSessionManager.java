package org.example.smartlibrary.cardgateway.session;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.cardgateway.transport.PcscProperties;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

/**
 * Owns open card sessions ("VirtualCardManager" in the Master Spec): opaque ids, one request at a time
 * per session, idle expiry, and invalidation after any transport failure (the card state is then
 * unknown, so the session must not be reused).
 *
 * <p>Multi-card support (one independent virtual card per CardID) is NOT solved here: the JCIDE driver
 * exposes one virtual card per reader, see Master Spec §10 / OD-01.
 */
@Slf4j
@Component
public class CardSessionManager {

    private final ApduTransport transport;
    private final CardSessionProperties properties;
    private final PcscProperties pcscProperties;
    private final Clock clock;
    private final Map<String, CardSession> sessions = new ConcurrentHashMap<>();

    public CardSessionManager(ApduTransport transport, CardSessionProperties properties,
                              PcscProperties pcscProperties, Clock clock) {
        this.transport = transport;
        this.properties = properties;
        this.pcscProperties = pcscProperties;
        this.clock = clock;
    }

    /** Connects to the card; the caller must {@link #close} the returned id if its first step fails. */
    public String open(String openedBy) {
        ApduSession apdu = transport.openSession();
        String id = UUID.randomUUID().toString();
        sessions.put(id, new CardSession(id, apdu, openedBy, clock.instant()));
        log.info("Card session {} opened on '{}' by {}", id, apdu.readerName(), openedBy);
        return id;
    }

    /**
     * Runs {@code work} with exclusive use of the session. A {@link CardTransportException} closes the
     * session before propagating: after a lost response the applet state is unknown.
     */
    public <T> T use(String sessionId, BiFunction<ApduSession, SessionView, T> work) {
        CardSession session = require(sessionId);
        acquire(session);
        try {
            if (!sessions.containsKey(sessionId)) {
                throw new BusinessException(ErrorCode.CARD_SESSION_NOT_FOUND);
            }
            T result = work.apply(session.apdu, new SessionView(session));
            session.lastUsedAt = clock.instant();
            return result;
        } catch (CardTransportException ex) {
            discard(session, "transport failure " + ex.getReason());
            throw ex;
        } finally {
            session.lock.unlock();
        }
    }

    public void close(String sessionId) {
        CardSession session = require(sessionId);
        discard(session, "closed by client");
    }

    public String readerName(String sessionId) {
        return require(sessionId).apdu.readerName();
    }

    public Instant idleExpiresAt(String sessionId) {
        return require(sessionId).lastUsedAt.plus(properties.idleTimeout());
    }

    @Scheduled(fixedDelayString = "${app.card.session.sweep-interval:30s}")
    public void closeIdleSessions() {
        Instant cutoff = clock.instant().minus(properties.idleTimeout());
        for (CardSession session : sessions.values()) {
            if (session.lastUsedAt.isBefore(cutoff) && session.lock.tryLock()) {
                try {
                    if (session.lastUsedAt.isBefore(cutoff)) {
                        discard(session, "idle timeout");
                    }
                } finally {
                    session.lock.unlock();
                }
            }
        }
    }

    @PreDestroy
    public void closeAll() {
        sessions.values().forEach(session -> discard(session, "shutdown"));
    }

    int openCount() {
        return sessions.size();
    }

    private CardSession require(String sessionId) {
        CardSession session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null) {
            throw new BusinessException(ErrorCode.CARD_SESSION_NOT_FOUND);
        }
        return session;
    }

    private void acquire(CardSession session) {
        try {
            if (!session.lock.tryLock(pcscProperties.readerLockTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new BusinessException(ErrorCode.CARD_READER_BUSY, "Card session is busy with another request");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.CARD_READER_BUSY);
        }
    }

    private void discard(CardSession session, String reason) {
        if (sessions.remove(session.id, session)) {
            session.apdu.close();
            log.info("Card session {} closed ({})", session.id, reason);
        }
    }

    /** What a unit of work may read or record about its session. */
    public static final class SessionView {
        private final CardSession session;

        private SessionView(CardSession session) {
            this.session = session;
        }

        public String id() {
            return session.id;
        }

        public String cardUid() {
            return session.cardUid;
        }

        public void bindCardUid(String cardUid) {
            session.cardUid = cardUid;
        }
    }
}
