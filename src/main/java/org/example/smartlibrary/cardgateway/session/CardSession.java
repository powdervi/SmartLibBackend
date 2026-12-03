package org.example.smartlibrary.cardgateway.session;

import org.example.smartlibrary.cardgateway.transport.ApduSession;

import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A card connection kept open across HTTP requests, so that VERIFY_PIN and the protected reads that
 * follow run on the same applet session (Master Spec §5.3, §9.2). In memory only: never persisted,
 * and lost (card reset) when the backend restarts.
 */
final class CardSession {

    final String id;
    final ApduSession apdu;
    final String openedBy;
    final ReentrantLock lock = new ReentrantLock();
    volatile String cardUid;
    /** True after VERIFY_PIN answered 9000 on this session; cleared by any event that ends the applet PIN session. */
    volatile boolean pinVerified;
    volatile Instant lastUsedAt;

    CardSession(String id, ApduSession apdu, String openedBy, Instant now) {
        this.id = id;
        this.apdu = apdu;
        this.openedBy = openedBy;
        this.lastUsedAt = now;
    }
}
