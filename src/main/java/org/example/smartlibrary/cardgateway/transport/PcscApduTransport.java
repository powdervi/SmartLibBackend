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

/**
 * PC/SC transport via {@code javax.smartcardio}. Verified on this machine: the JCIDE driver exposes
 * "JAVACOS Virtual Contact Reader 0" through the Windows Smart Card service (SCardSvr).
 *
 * <ul>
 *   <li>One session per reader at a time: a {@link Semaphore} (not a thread-owned lock, because a session
 *       spans several HTTP requests) plus PC/SC exclusive access.</li>
 *   <li>Every PC/SC call of a session (connect, beginExclusive, transmit, endExclusive, disconnect) runs on
 *       that session's single dedicated thread: SunPCSC binds exclusive access to the thread that called
 *       {@code beginExclusive} and rejects transmits from any other thread.</li>
 *   <li>{@code javax.smartcardio} has no I/O timeout, so callers wait at most {@code commandTimeout};
 *       a transmit that times out is POSSIBLY_DELIVERED.</li>
 *   <li>Logs only INS/lengths/SW, never APDU data.</li>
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
            Card card = await(io.submit(this::connectExclusive));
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

    /** Runs on the session thread. */
    private Card connectExclusive() {
        CardTerminal terminal = terminalFactory.terminals().getTerminal(properties.readerName());
        if (terminal == null) {
            throw CardTransportException.notSent(Reason.READER_NOT_FOUND,
                    "PC/SC reader '" + properties.readerName() + "' not found");
        }
        Card card;
        try {
            if (!terminal.isCardPresent()) {
                throw CardTransportException.notSent(Reason.CARD_NOT_PRESENT,
                        "No card in reader '" + properties.readerName() + "' (is the JCIDE simulator running?)");
            }
            card = terminal.connect("*");
        } catch (CardException ex) {
            throw new CardTransportException(Reason.CONNECT_FAILED, Delivery.NOT_SENT,
                    "Cannot connect to card in '" + properties.readerName() + "'", ex);
        }
        try {
            card.beginExclusive();
        } catch (CardException ex) {
            disconnectQuietly(card);
            throw new CardTransportException(Reason.READER_BUSY, Delivery.NOT_SENT,
                    "Reader is used exclusively by another process", ex);
        }
        log.debug("PC/SC session opened on '{}' protocol={}", properties.readerName(), card.getProtocol());
        return card;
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

    private final class PcscSession implements ApduSession {

        private final String readerName;
        private final Card card;
        private final CardChannel channel;
        private final ExecutorService io;
        private final AtomicBoolean closed = new AtomicBoolean();

        private PcscSession(String readerName, Card card, ExecutorService io) {
            this.readerName = readerName;
            this.card = card;
            this.channel = card.getBasicChannel();
            this.io = io;
        }

        @Override
        public ResponseApdu transmit(CommandApdu command) {
            if (closed.get()) {
                throw new IllegalStateException("Session closed");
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
                log.warn("APDU {} failed: {}", command, ex.getCause().getClass().getSimpleName());
                throw new CardTransportException(Reason.IO_ERROR, Delivery.POSSIBLY_DELIVERED,
                        "Card communication failed", ex.getCause());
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

        /** Ends exclusive access and resets the card (clears the applet PIN session), on the session thread. */
        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                Future<?> done = io.submit(() -> {
                    try {
                        card.endExclusive();
                    } catch (CardException | RuntimeException ignored) {
                        // reset below releases it anyway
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
