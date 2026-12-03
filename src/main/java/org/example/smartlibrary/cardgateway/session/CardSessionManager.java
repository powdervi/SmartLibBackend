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
 * unknown, so the session must not be reused). Each session belongs to the authenticated principal that
 * opened it; any other caller, including another ADMIN, gets {@code CARD_SESSION_NOT_FOUND}.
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
    public String open(String owner) {
        requireOwner(owner);
        ApduSession apdu = transport.openSession();
        String id = UUID.randomUUID().toString();
        sessions.put(id, new CardSession(id, apdu, owner, clock.instant()));
        log.info("Card session {} opened on '{}' by {}", id, apdu.readerName(), owner);
        return id;
    }

    /**
     * Runs {@code work} with exclusive use of the session. Only the principal that opened the session may use it.
     *
     * <p>One call is one PC/SC exclusive unit ({@link ApduSession#exclusive}): exclusive access is taken just
     * before {@code work} and ended right after it, so no other PC/SC client can interleave APDUs inside it, and
     * nothing is held while the client waits between requests. Put every APDU that must be atomic (e.g. a
     * business command and its read-back) in the same {@code work}. Between calls the card handle stays
     * connected, so the applet stays selected and a PIN session survives (no SELECT, no reset).
     *
     * <p>A {@link CardTransportException} closes the session before propagating: after a lost response, or a card
     * reset by another program, the applet state is unknown.
     */
    public <T> T use(String sessionId, String caller, BiFunction<ApduSession, SessionView, T> work) {
        CardSession session = require(sessionId, caller);
        acquire(session);
        try {
            if (!sessions.containsKey(sessionId)) {
                throw new BusinessException(ErrorCode.CARD_SESSION_NOT_FOUND);
            }
            SessionView view = new SessionView(session);
            T result = session.apdu.exclusive(() -> work.apply(session.apdu, view));
            session.lastUsedAt = clock.instant();
            return result;
        } catch (CardTransportException ex) {
            discard(session, "transport failure " + ex.getReason());
            throw ex;
        } finally {
            session.lock.unlock();
        }
    }

    /** Closes the session (card reset, reader released). Only its owner may close it; idle expiry covers the rest. */
    public void close(String sessionId, String caller) {
        CardSession session = require(sessionId, caller);
        discard(session, "closed by client");
    }

    public String readerName(String sessionId, String caller) {
        return require(sessionId, caller).apdu.readerName();
    }

    public Instant idleExpiresAt(String sessionId, String caller) {
        return require(sessionId, caller).lastUsedAt.plus(properties.idleTimeout());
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

    /**
     * A session owned by someone else is reported exactly like a missing one (404), so a caller cannot learn
     * which session ids exist. The owner is the authenticated username that opened it.
     */
    private CardSession require(String sessionId, String caller) {
        requireOwner(caller);
        CardSession session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null) {
            throw new BusinessException(ErrorCode.CARD_SESSION_NOT_FOUND);
        }
        if (!session.openedBy.equals(caller)) {
            log.warn("Card session {} requested by {} but owned by another user: refused", session.id, caller);
            throw new BusinessException(ErrorCode.CARD_SESSION_NOT_FOUND);
        }
        return session;
    }

    private static void requireOwner(String principal) {
        if (principal == null || principal.isBlank()) {
            throw new IllegalArgumentException("An authenticated principal is required for card sessions");
        }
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

        /** Binding a different CardID ends any PIN session recorded for the previous one. */
        public void bindCardUid(String cardUid) {
            if (session.cardUid != null && !session.cardUid.equals(cardUid)) {
                session.pinVerified = false;
            }
            session.cardUid = cardUid;
        }

        /**
         * Backend's record that VERIFY_PIN succeeded on this session. Only a gate that avoids sending protected
         * reads before PIN: the card remains the authority (it answers 6982 if its PIN session is gone).
         */
        public boolean pinVerified() {
            return session.pinVerified;
        }

        public void markPinVerified() {
            session.pinVerified = true;
        }

        public void clearPinVerified() {
            session.pinVerified = false;
        }
    }
}
