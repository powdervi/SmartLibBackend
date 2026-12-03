package org.example.smartlibrary.cardgateway.transport;

import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Delivery;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;

import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import javax.smartcardio.TerminalFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * PC/SC transport via {@code javax.smartcardio}. Verified on this machine: the JCIDE driver exposes
 * "JAVACOS Virtual Contact Reader 0" through the Windows Smart Card service (SCardSvr).
 *
 * <ul>
 *   <li><b>Card handle vs. exclusive access.</b> A session keeps its card handle (shared-mode connection)
 *       open across HTTP requests, so the applet PIN session survives between requests. PC/SC exclusive
 *       access ({@code SCardBeginTransaction}) is taken only around one sequence of APDUs
 *       ({@link ApduSession#exclusive}) and ended right after with {@code SCARD_LEAVE_CARD}, which neither
 *       resets the card nor deselects the applet. Holding a transaction while waiting for a user makes
 *       Windows reset the card after ~5 s of inactivity ({@code SCARD_W_RESET_CARD}, observed on JCIDE
 *       after 20-37 s in M1 E2E).</li>
 *   <li><b>One backend session per reader</b>: a {@link Semaphore} held for the whole session (not a
 *       thread-owned lock, because a session spans several HTTP requests). It does not stop programs
 *       outside this backend from using the reader between two units; a reset by such a program is
 *       detected by the next {@code beginExclusive}/transmit and invalidates the session.</li>
 *   <li>Every PC/SC call of a session (connect, beginExclusive, transmit, endExclusive, disconnect) runs on
 *       that session's single dedicated thread: SunPCSC binds exclusive access to the thread that called
 *       {@code beginExclusive} and rejects transmits from any other thread.</li>
 *   <li>{@code javax.smartcardio} has no I/O timeout, so callers wait at most {@code commandTimeout};
 *       a transmit that times out is POSSIBLY_DELIVERED.</li>
 *   <li>Logs only INS/lengths/SW and PC/SC error codes, never APDU data.</li>
 * </ul>
 */
@Slf4j
public class PcscApduTransport implements ApduTransport {

    private final PcscProperties properties;
    private final TerminalFactory terminalFactory;
    private final Semaphore readerPermit = new Semaphore(1);

    public PcscApduTransport(PcscProperties properties, TerminalFactory terminalFactory) {
        this.properties = properties;
        this.terminalFactory = terminalFactory;
    }

    @Override
    public ApduSession openSession() {
        acquireReader();
        ExecutorService io = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "pcsc-io");
            thread.setDaemon(true);
            return thread;
        });
        try {
            Card card = await(io.submit(this::connect));
            return new PcscSession(properties.readerName(), card, io);
        } catch (RuntimeException ex) {
            io.shutdownNow();
            readerPermit.release();
            throw ex;
        }
    }

    @Override
    public List<ReaderInfo> readers() {
        List<ReaderInfo> result = new ArrayList<>();
        try {
            for (CardTerminal terminal : terminalFactory.terminals().list()) {
                boolean present;
                try {
                    present = terminal.isCardPresent();
                } catch (CardException ex) {
                    present = false;
                }
                result.add(new ReaderInfo(terminal.getName(), present, terminal.getName().equals(properties.readerName())));
            }
        } catch (CardException | RuntimeException ex) {
            log.warn("Cannot list PC/SC readers: {}", ex.getMessage());
        }
        return result;
    }

    /** Runs on the session thread. Shared-mode connection; exclusive access is taken per unit of work. */
    private Card connect() {
        CardTerminal terminal = terminalFactory.terminals().getTerminal(properties.readerName());
        if (terminal == null) {
            throw CardTransportException.notSent(Reason.READER_NOT_FOUND,
                    "PC/SC reader '" + properties.readerName() + "' not found");
        }
        try {
            if (!terminal.isCardPresent()) {
                throw CardTransportException.notSent(Reason.CARD_NOT_PRESENT,
                        "No card in reader '" + properties.readerName() + "' (is the JCIDE simulator running?)");
            }
            Card card = terminal.connect("*");
            log.debug("PC/SC card handle opened on '{}' protocol={}", properties.readerName(), card.getProtocol());
            return card;
        } catch (CardException ex) {
            throw new CardTransportException(Reason.CONNECT_FAILED, Delivery.NOT_SENT,
                    "Cannot connect to card in '" + properties.readerName() + "' (" + pcscCode(ex) + ")", ex);
        }
    }

    /** Waits for a connect step; nothing has been transmitted yet, so every failure is NOT_SENT. */
    private <T> T await(Future<T> pending) {
        try {
            return pending.get(properties.commandTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof CardTransportException transportFailure) {
                throw transportFailure;
            }
            throw new CardTransportException(Reason.CONNECT_FAILED, Delivery.NOT_SENT,
                    "Cannot connect to card in '" + properties.readerName() + "'", ex.getCause());
        } catch (TimeoutException ex) {
            pending.cancel(true);
            throw new CardTransportException(Reason.CONNECT_FAILED, Delivery.NOT_SENT,
                    "Connecting to '" + properties.readerName() + "' timed out", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CardTransportException(Reason.CONNECT_FAILED, Delivery.NOT_SENT, "Interrupted while connecting", ex);
        }
    }

    private void acquireReader() {
        try {
            if (!readerPermit.tryAcquire(properties.readerLockTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                throw CardTransportException.notSent(Reason.READER_BUSY, "Card reader is busy with another session");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw CardTransportException.notSent(Reason.READER_BUSY, "Interrupted while waiting for the card reader");
        }
    }

    private static void disconnectQuietly(Card card) {
        try {
            card.disconnect(true);
        } catch (CardException | RuntimeException ignored) {
            // best effort
        }
    }

    /**
     * The PC/SC error name (e.g. {@code SCARD_W_RESET_CARD}) carried by SunPCSC's {@code PCSCException}, or the
     * innermost exception type. Contains no APDU data, so it is safe to log.
     */
    static String pcscCode(Throwable failure) {
        Throwable cause = failure;
        String code = failure == null ? "unknown" : failure.getClass().getSimpleName();
        while (cause != null) {
            if ("PCSCException".equals(cause.getClass().getSimpleName()) && cause.getMessage() != null) {
                return cause.getMessage();
            }
            code = cause.getClass().getSimpleName();
            cause = cause.getCause() == cause ? null : cause.getCause();
        }
        return code;
    }

    private final class PcscSession implements ApduSession {

        private final String readerName;
        private final Card card;
        private final CardChannel channel;
        private final ExecutorService io;
        private final AtomicBoolean closed = new AtomicBoolean();
        /** True only between a successful beginExclusive and the matching endExclusive. */
        private volatile boolean inExclusive;

        private PcscSession(String readerName, Card card, ExecutorService io) {
            this.readerName = readerName;
            this.card = card;
            this.channel = card.getBasicChannel();
            this.io = io;
        }

        @Override
        public <T> T exclusive(Supplier<T> work) {
            if (closed.get()) {
                throw CardTransportException.notSent(Reason.IO_ERROR, "Card session is closed");
            }
            if (inExclusive) {
                return work.get(); // nested unit: already exclusive
            }
            beginExclusive();
            inExclusive = true;
            boolean transportFailed = false;
            try {
                return work.get();
            } catch (CardTransportException ex) {
                // The session is about to be discarded; close() ends exclusive access and resets the card,
                // without queuing behind a transmit that may still be stuck on the I/O thread.
                transportFailed = true;
                throw ex;
            } finally {
                inExclusive = false;
                if (!transportFailed) {
                    endExclusive();
                }
            }
        }

        private void beginExclusive() {
            Future<Void> pending;
            try {
                pending = io.submit(() -> {
                    card.beginExclusive();
                    if (closed.get()) {
                        // The caller gave up waiting and the session was closed meanwhile: never keep a
                        // transaction on a handle nobody will use.
                        try {
                            card.endExclusive();
                        } finally {
                            disconnectQuietly(card);
                        }
                    }
                    return null;
                });
            } catch (RuntimeException ex) {
                throw new CardTransportException(Reason.IO_ERROR, Delivery.NOT_SENT, "Session I/O thread is gone", ex);
            }
            try {
                pending.get(properties.commandTimeout().toMillis(), TimeUnit.MILLISECONDS);
                log.debug("PC/SC exclusive BEGIN on '{}'", readerName);
            } catch (ExecutionException ex) {
                String code = pcscCode(ex.getCause());
                log.warn("beginExclusive on '{}' failed: {} (card reset, removed or handle invalid)", readerName, code);
                throw new CardTransportException(Reason.IO_ERROR, Delivery.NOT_SENT,
                        "Cannot obtain exclusive access to the card (" + code + ")", ex.getCause());
            } catch (TimeoutException ex) {
                pending.cancel(true);
                log.warn("beginExclusive on '{}' timed out after {}: another PC/SC client holds the card",
                        readerName, properties.commandTimeout());
                throw new CardTransportException(Reason.READER_BUSY, Delivery.NOT_SENT,
                        "Another program is using the card reader", ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new CardTransportException(Reason.IO_ERROR, Delivery.NOT_SENT,
                        "Interrupted while waiting for exclusive access", ex);
            }
        }

        /**
         * Ends exclusive access with SCARD_LEAVE_CARD (no reset, applet stays selected). If that fails the
         * transaction may still be held, so the session is closed (card reset) rather than left in that
         * state; the next request then gets CARD_SESSION_NOT_FOUND / a transport error.
         */
        private void endExclusive() {
            try {
                io.submit(() -> {
                    card.endExclusive();
                    return null;
                }).get(properties.commandTimeout().toMillis(), TimeUnit.MILLISECONDS);
                log.debug("PC/SC exclusive END on '{}' (card left as is)", readerName);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted while ending exclusive access on '{}': closing the session", readerName);
                close();
            } catch (ExecutionException | TimeoutException | RuntimeException ex) {
                Throwable cause = ex instanceof ExecutionException ? ex.getCause() : ex;
                log.warn("endExclusive on '{}' failed: {}: closing the session", readerName, pcscCode(cause));
                close();
            }
        }

        @Override
        public ResponseApdu transmit(CommandApdu command) {
            if (closed.get()) {
                throw CardTransportException.notSent(Reason.IO_ERROR, "Card session is closed");
            }
            if (!inExclusive) {
                throw new IllegalStateException("transmit() must run inside ApduSession.exclusive(...)");
            }
            CommandAPDU apdu = new CommandAPDU(command.toBytes());
            Callable<ResponseAPDU> exchange = () -> channel.transmit(apdu);
            Future<ResponseAPDU> pending;
            try {
                pending = io.submit(exchange);
            } catch (RuntimeException ex) {
                throw new CardTransportException(Reason.IO_ERROR, Delivery.NOT_SENT, "Session I/O thread is gone", ex);
            }
            try {
                ResponseAPDU raw = pending.get(properties.commandTimeout().toMillis(), TimeUnit.MILLISECONDS);
                ResponseApdu response = ResponseApdu.fromBytes(raw.getBytes());
                log.debug("APDU {} -> {}", command, response);
                return response;
            } catch (TimeoutException ex) {
                pending.cancel(true);
                log.warn("APDU {} timed out after {}", command, properties.commandTimeout());
                throw new CardTransportException(Reason.TIMEOUT, Delivery.POSSIBLY_DELIVERED,
                        "No response from card within " + properties.commandTimeout(), ex);
            } catch (ExecutionException ex) {
                String code = pcscCode(ex.getCause());
                log.warn("APDU {} failed: {}", command, code);
                throw new CardTransportException(Reason.IO_ERROR, Delivery.POSSIBLY_DELIVERED,
                        "Card communication failed (" + code + ")", ex.getCause());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new CardTransportException(Reason.IO_ERROR, Delivery.POSSIBLY_DELIVERED,
                        "Interrupted while waiting for the card", ex);
            }
        }

        @Override
        public String readerName() {
            return readerName;
        }

        /**
         * Ends the session: releases exclusive access if a failed unit left it held, then disconnects with
         * reset, which clears the applet PIN session. Runs on the session thread.
         */
        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                Future<?> done = io.submit(() -> {
                    try {
                        card.endExclusive();
                    } catch (CardException | RuntimeException notHeld) {
                        // normal: exclusive access is only held inside a unit of work
                    }
                    disconnectQuietly(card);
                });
                done.get(properties.commandTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException | RuntimeException ex) {
                log.warn("PC/SC session on '{}' did not close cleanly: {}", readerName, ex.getClass().getSimpleName());
            } finally {
                io.shutdownNow();
                readerPermit.release();
            }
        }
    }
}
