package org.example.smartlibrary.card.issue;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps the PUK of an ISSUE_CARD operation IN MEMORY ONLY (never MySQL, never logs) for
 * {@link CardIssueProperties#pukReplayWindow()}, so that the issuing ADMIN can receive it again when the first
 * HTTP response was lost (same idempotency key) or when an UNKNOWN issue is reconciled as applied.
 * Lost on restart by design. Wiped on expiry, on failure of the operation and at shutdown.
 * Decision pending Project Lead approval (D-2 / M2-D3).
 */
@Slf4j
@Component
public class PukEscrow {

    private record Entry(long actorUserId, char[] puk, Instant expiresAt) {
    }

    private final Map<Long, Entry> entries = new ConcurrentHashMap<>();
    private final CardIssueProperties properties;
    private final Clock clock;

    public PukEscrow(CardIssueProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** Stores a copy of {@code puk}; the caller still wipes its own array. */
    public void hold(long operationId, long actorUserId, char[] puk) {
        if (properties.pukReplayWindow().isZero() || properties.pukReplayWindow().isNegative()) {
            return;
        }
        Entry previous = entries.put(operationId, new Entry(actorUserId, puk.clone(),
                clock.instant().plus(properties.pukReplayWindow())));
        if (previous != null) {
            Arrays.fill(previous.puk(), '\0');
        }
    }

    /** The PUK, only for the ADMIN who issued the card and only inside the window. */
    public Optional<String> peek(long operationId, long actorUserId) {
        Entry entry = entries.get(operationId);
        if (entry == null || entry.actorUserId() != actorUserId) {
            return Optional.empty();
        }
        if (!clock.instant().isBefore(entry.expiresAt())) {
            discard(operationId);
            return Optional.empty();
        }
        return Optional.of(new String(entry.puk()));
    }

    public void discard(long operationId) {
        Entry entry = entries.remove(operationId);
        if (entry != null) {
            Arrays.fill(entry.puk(), '\0');
        }
    }

    @Scheduled(fixedDelayString = "${app.card.session.sweep-interval:30s}")
    public void purgeExpired() {
        Instant now = clock.instant();
        entries.forEach((id, entry) -> {
            if (!now.isBefore(entry.expiresAt())) {
                discard(id);
                log.info("PUK of card operation {} dropped from memory (replay window over)", id);
            }
        });
    }

    @PreDestroy
    public void wipeAll() {
        entries.keySet().forEach(this::discard);
    }

    int size() {
        return entries.size();
    }
}
