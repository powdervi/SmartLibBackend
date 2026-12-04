package org.example.smartlibrary.cardgateway.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.cardgateway.apdu.CardCommandException;
import org.example.smartlibrary.cardgateway.apdu.CardRejection;
import org.example.smartlibrary.cardgateway.apdu.StatusWordMapper;
import org.example.smartlibrary.cardgateway.apdu.StatusWords;
import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.CardSecret;
import org.example.smartlibrary.cardgateway.codec.ChipState;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.codec.MalformedCardResponseException;
import org.example.smartlibrary.cardgateway.dto.CardProfileResponse;
import org.example.smartlibrary.cardgateway.dto.CardSessionResponse;
import org.example.smartlibrary.cardgateway.dto.ChangePinResponse;
import org.example.smartlibrary.cardgateway.dto.ChipStatusResponse;
import org.example.smartlibrary.cardgateway.dto.OpenCardSessionRequest;
import org.example.smartlibrary.cardgateway.dto.VerifyPinResponse;
import org.example.smartlibrary.cardgateway.dto.VirtualReaderResponse;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.cardgateway.transport.PcscProperties;
import org.example.smartlibrary.common.api.FieldViolation;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Card Reader use case (Master Spec §9.2): open a session (SELECT + GET_STATUS), re-read the status,
 * VERIFY_PIN and GET_INFO on the same card handle (no re-SELECT), close. Before PIN only GET_STATUS data
 * is returned. Deliberately NOT @Transactional: APDU I/O happens with no DB connection held; the
 * MySQL lookup by CardID is a short read afterwards.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CardSessionService {

    private static final String BLANK_UID = "0000000000000000";

    private final CardSessionManager sessions;
    private final CardGateway gateway;
    private final ApduTransport transport;
    private final PcscProperties pcscProperties;
    private final CardRepository cardRepository;
    private final Clock clock;

    public List<VirtualReaderResponse> readers() {
        return transport.readers().stream()
                .map(reader -> new VirtualReaderResponse(reader.name(), reader.cardPresent(), reader.configured()))
                .toList();
    }

    public CardSessionResponse open(OpenCardSessionRequest request, String username) {
        if (request.readerName() != null && !request.readerName().equals(pcscProperties.readerName())) {
            throw new BusinessException(ErrorCode.CARD_READER_NOT_FOUND);
        }
        Optional<Card> expected = Optional.empty();
        if (request.cardId() != null) {
            expected = Optional.of(cardRepository.findById(request.cardId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.CARD_NOT_FOUND)));
        }

        String sessionId = CardErrors.translateRead(() -> sessions.open(username));
        boolean keep = false;
        try {
            ChipStatus chip = CardErrors.translateRead(() -> sessions.use(sessionId, username, (apdu, view) -> {
                gateway.selectApplet(apdu);
                ChipStatus status = gateway.readStatus(apdu);
                view.bindCardUid(status.cardUid());
                return status;
            }));
            Optional<Card> registered = lookup(chip);
            if (expected.isPresent() && !expected.get().getCardUid().equals(chip.cardUid())) {
                throw new BusinessException(ErrorCode.CARD_MISMATCH,
                        "Card in the reader is not card " + expected.get().getId());
            }
            keep = true;
            return new CardSessionResponse(sessionId, sessions.readerName(sessionId, username), "CONNECTED",
                    sessions.idleExpiresAt(sessionId, username), toResponse(chip, registered));
        } finally {
            if (!keep) {
                closeQuietly(sessionId, username);
            }
        }
    }

    public ChipStatusResponse status(String sessionId, String username) {
        ChipStatus chip = onBoundCard(sessionId, username, (apdu, view, status) -> status);
        return toResponse(chip, lookup(chip));
    }

    /**
     * VERIFY_PIN on the open session (Master Spec §9.2): no SELECT (it would end the PIN session), one exclusive
     * unit of GET_STATUS (same card? issued? blocked?) → VERIFY_PIN → GET_STATUS (tries after the attempt).
     * Never retried: every attempt counts against the card's 3 tries. The PIN is wiped after use, never logged.
     */
    public VerifyPinResponse verifyPin(String sessionId, String username, char[] pin) {
        try (CardSecret secret = CardSecret.pin(pin)) {
            ChipStatus after = onBoundCard(sessionId, username, (apdu, view, before) -> {
                switch (before.state()) {
                    case BLANK -> throw new BusinessException(ErrorCode.CARD_NOT_ISSUED);
                    case PIN_BLOCKED -> throw pinBlocked();
                    case DESTROYED -> throw new BusinessException(ErrorCode.CARD_DESTROYED);
                    case ACTIVE -> { }
                }
                view.clearPinVerified();   // a failed attempt leaves the applet without a PIN session
                try {
                    gateway.verifyPin(apdu, secret);
                } catch (CardCommandException rejected) {
                    throw pinRejection(rejected);
                }
                view.markPinVerified();
                return gateway.readStatus(apdu);
            });
            log.info("Card session {}: PIN verified on card {}", sessionId, after.cardUid());
            return new VerifyPinResponse(true, after.cardUid(), after.state(), after.pinTriesLeft(), clock.instant());
        } finally {
            Arrays.fill(pin, '\0');
        }
    }

    /**
     * GET_INFO on the open session, only after VERIFY_PIN succeeded on this same session. Without that, nothing
     * is sent to the card and {@code CARD_PIN_NOT_VERIFIED} is returned; if the card itself says 6982 (its PIN
     * session ended, e.g. another program re-selected the applet), the backend flag is cleared too.
     */
    public CardProfileResponse profile(String sessionId, String username) {
        record Read(ChipStatus status, CardProfile profile) {
        }
        Read read = onBoundCard(sessionId, username, (apdu, view, status) -> {
            if (!view.pinVerified()) {
                throw new BusinessException(ErrorCode.CARD_PIN_NOT_VERIFIED);
            }
            try {
                return new Read(status, gateway.readProfile(apdu));
            } catch (CardCommandException rejected) {
                if (rejected.getRejection() == CardRejection.PIN_REQUIRED) {
                    view.clearPinVerified();
                    throw new BusinessException(ErrorCode.CARD_PIN_NOT_VERIFIED,
                            "The card has no PIN session any more; verify the PIN again");
                }
                throw rejected;
            }
        });
        CardProfile p = read.profile();
        return new CardProfileResponse(read.status().cardUid(), p.studentCode(), p.fullName(), p.birthDate(),
                p.classDepartment(), p.expiryDate(), CardProfileResponse.SOURCE_CHIP, clock.instant());
    }

    /**
     * CHANGE_PIN on the open session (M3-PIN). One exclusive unit, no SELECT: GET_STATUS (same card, ACTIVE, not
     * blocked) → MySQL check (the chip's CardID is an ISSUED, ACTIVE card) → VERIFY_PIN(old) → CHANGE_PIN(old, new)
     * → GET_STATUS read-back. CHANGE_PIN is sent only after VERIFY_PIN answered 9000, at most once, and never
     * retried. A lost response after it was sent is {@code CARD_PIN_CHANGE_UNKNOWN}: the PIN is then either the old or
     * the new one and the backend does not probe it with VERIFY_PIN (each wrong try costs one of 3). Both PINs are
     * wiped after use, never logged, stored or returned. MySQL is only read (no PIN, no password_hash).
     */
    public ChangePinResponse changePin(String sessionId, String username, char[] oldPin, char[] newPin) {
        try {
            if (Arrays.equals(oldPin, newPin)) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.getDefaultMessage(),
                        Map.of(), List.of(new FieldViolation("newPin", "must differ from oldPin")));
            }
            try (CardSecret oldSecret = CardSecret.pin(oldPin); CardSecret newSecret = CardSecret.pin(newPin)) {
                PinChange change = new PinChange();
                ChipStatus after;
                try {
                    after = onBoundCard(sessionId, username, (apdu, view, before) -> {
                        requirePinUsable(before);
                        change.card = requireActiveCard(before.cardUid());
                        change.cardUid = before.cardUid();
                        view.clearPinVerified();   // a failed VERIFY_PIN leaves the applet without a PIN session
                        try {
                            gateway.verifyPin(apdu, oldSecret);
                        } catch (CardCommandException rejected) {
                            throw pinRejection(rejected);
                        }
                        view.markPinVerified();
                        change.sent = true;
                        try {
                            change.sw = gateway.changePin(apdu, oldSecret, newSecret);
                        } catch (CardTransportException lost) {
                            change.transportFailure = lost;
                            throw lost;
                        }
                        if (change.sw != StatusWords.SUCCESS) {
                            throw changeRejection(change.sw, view);
                        }
                        // The applet re-verifies with the new PIN: the PIN session (and the backend flag) stays.
                        try {
                            return gateway.readStatus(apdu);
                        } catch (CardCommandException | MalformedCardResponseException | CardTransportException ex) {
                            change.readBackFailure = ex;
                            return null;
                        }
                    });
                } catch (BusinessException ex) {
                    if (change.transportFailure != null) {
                        throw lostChangePin(sessionId, change, ex);
                    }
                    throw ex;
                }
                if (change.readBackFailure instanceof CardTransportException) {
                    closeQuietly(sessionId, username);
                }
                if (change.readBackFailure != null) {
                    log.warn("Card session {}: CHANGE_PIN 9000, read-back failed: {}", sessionId,
                            change.readBackFailure.getClass().getSimpleName());
                }
                log.info("Card session {}: PIN changed on card {} (card id {})", sessionId, change.cardUid,
                        change.card.getId());
                return new ChangePinResponse(true, change.cardUid, change.card.getId(),
                        after == null ? null : after.state(), after == null ? null : after.pinTriesLeft(),
                        !(change.readBackFailure instanceof CardTransportException),
                        clock.instant());
            }
        } finally {
            Arrays.fill(oldPin, '\0');
            Arrays.fill(newPin, '\0');
        }
    }

    /** Before any PIN is sent: the chip must be ACTIVE with PIN tries left. */
    private static void requirePinUsable(ChipStatus status) {
        switch (status.state()) {
            case BLANK -> throw new BusinessException(ErrorCode.CARD_NOT_ISSUED);
            case PIN_BLOCKED -> throw pinBlocked();
            case DESTROYED -> throw new BusinessException(ErrorCode.CARD_DESTROYED);
            case ACTIVE -> { }
        }
    }

    /** The chip's CardID must be a card the library issued and has not revoked/replaced. Short read, no APDU. */
    private Card requireActiveCard(String cardUid) {
        Card card = cardRepository.findByCardUid(cardUid)
                .orElseThrow(() -> new BusinessException(ErrorCode.CARD_NOT_REGISTERED,
                        ErrorCode.CARD_NOT_REGISTERED.getDefaultMessage(), Map.of("cardUid", cardUid)));
        if (card.getIssuanceStatus() != CardIssuanceStatus.ISSUED
                || card.getManagementStatus() != CardManagementStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.CARD_NOT_ACTIVE, ErrorCode.CARD_NOT_ACTIVE.getDefaultMessage(),
                    Map.of("cardId", card.getId(), "issuanceStatus", card.getIssuanceStatus().name(),
                            "managementStatus", card.getManagementStatus().name()));
        }
        return card;
    }

    /** CHANGE_PIN answered non-9000: the applet changed nothing (it changes the PIN in one transaction). */
    private static BusinessException changeRejection(int sw, CardSessionManager.SessionView view) {
        String hex = String.format("%04X", sw);
        CardRejection rejection = StatusWordMapper.classify(sw);
        log.warn("CHANGE_PIN rejected by the card: SW={} ({})", hex, rejection);
        return switch (rejection) {
            case WRONG_SECRET -> {
                view.clearPinVerified();
                yield new BusinessException(ErrorCode.CARD_PIN_INCORRECT, ErrorCode.CARD_PIN_INCORRECT.getDefaultMessage(),
                        Map.of("pinTriesLeft", StatusWords.remainingTries(sw)));
            }
            case AUTH_BLOCKED -> {
                view.clearPinVerified();
                yield pinBlocked();
            }
            case PIN_REQUIRED -> {
                view.clearPinVerified();
                yield new BusinessException(ErrorCode.CARD_PIN_NOT_VERIFIED,
                        "The card has no PIN session any more; verify the PIN again");
            }
            case CONDITIONS_NOT_SATISFIED -> {
                view.clearPinVerified();
                yield new BusinessException(ErrorCode.CARD_NOT_ISSUED);
            }
            default -> new BusinessException(ErrorCode.CARD_COMMAND_REJECTED,
                    ErrorCode.CARD_COMMAND_REJECTED.getDefaultMessage() + " (CHANGE_PIN, SW=" + hex + ")",
                    Map.of("sw", hex, "pinChanged", false));
        };
    }

    /**
     * CHANGE_PIN was handed to the transport and no status word came back. NOT_SENT: the PIN is unchanged. Otherwise
     * the outcome is UNKNOWN. The session was already closed by the manager; nothing is resent or probed.
     */
    private static BusinessException lostChangePin(String sessionId, PinChange change, BusinessException translated) {
        CardTransportException lost = change.transportFailure;
        if (lost.getDelivery() == CardTransportException.Delivery.NOT_SENT) {
            log.warn("Card session {}: CHANGE_PIN not sent ({}); PIN unchanged", sessionId, lost.getReason());
            Map<String, Object> details = new java.util.LinkedHashMap<>(translated.getDetails());
            details.put("pinChanged", false);
            return new BusinessException(translated.getErrorCode(), translated.getMessage(), details);
        }
        log.error("Card session {}: CHANGE_PIN outcome UNKNOWN on card {} ({}); not retried, PIN not probed",
                sessionId, change.cardUid, lost.getReason());
        return new BusinessException(ErrorCode.CARD_PIN_CHANGE_UNKNOWN,
                ErrorCode.CARD_PIN_CHANGE_UNKNOWN.getDefaultMessage(),
                Map.of("cardUid", change.cardUid, "cardId", change.card.getId(), "outcome", "UNKNOWN"));
    }

    /** What happened inside the change-PIN unit; read after it returns or throws. */
    private static final class PinChange {
        Card card;
        String cardUid;
        boolean sent;
        Integer sw;
        CardTransportException transportFailure;
        RuntimeException readBackFailure;
    }

    /**
     * Runs {@code work} in one exclusive unit after a GET_STATUS that proves the session still talks to the card it
     * was opened on (GET_STATUS does not end the PIN session). A different card closes the session.
     */
    private <T> T onBoundCard(String sessionId, String username, BoundWork<T> work) {
        try {
            return CardErrors.translateRead(() -> sessions.use(sessionId, username, (apdu, view) -> {
                ChipStatus status = gateway.readStatus(apdu);
                if (view.cardUid() != null && !view.cardUid().equals(status.cardUid())) {
                    throw new CardSwappedException();
                }
                return work.run(apdu, view, status);
            }));
        } catch (CardSwappedException ex) {
            // A different chip behind the same session: anything bound to it (PIN state) is void.
            closeQuietly(sessionId, username);
            throw new BusinessException(ErrorCode.CARD_MISMATCH, "The card in the reader changed; open a new session");
        }
    }

    @FunctionalInterface
    private interface BoundWork<T> {
        T run(ApduSession apdu, CardSessionManager.SessionView view, ChipStatus status);
    }

    private static BusinessException pinRejection(CardCommandException rejected) {
        return switch (rejected.getRejection()) {
            case WRONG_SECRET -> new BusinessException(ErrorCode.CARD_PIN_INCORRECT,
                    ErrorCode.CARD_PIN_INCORRECT.getDefaultMessage(),
                    Map.of("pinTriesLeft", rejected.remainingTries()));
            case AUTH_BLOCKED -> pinBlocked();
            default -> throw rejected;
        };
    }

    private static BusinessException pinBlocked() {
        return new BusinessException(ErrorCode.CARD_PIN_BLOCKED, ErrorCode.CARD_PIN_BLOCKED.getDefaultMessage(),
                Map.of("pinTriesLeft", 0));
    }

    public void close(String sessionId, String username) {
        sessions.close(sessionId, username);
    }

    private Optional<Card> lookup(ChipStatus chip) {
        if (chip.state() == ChipState.BLANK || BLANK_UID.equals(chip.cardUid())) {
            return Optional.empty();
        }
        return cardRepository.findByCardUid(chip.cardUid());
    }

    private ChipStatusResponse toResponse(ChipStatus chip, Optional<Card> registered) {
        return new ChipStatusResponse(chip.cardUid(), chip.state(), chip.pinTriesLeft(), chip.pukTriesLeft(),
                clock.instant(), registered.map(Card::getId).orElse(null),
                registered.map(Card::getStudentId).orElse(null));
    }

    private void closeQuietly(String sessionId, String username) {
        try {
            sessions.close(sessionId, username);
        } catch (BusinessException alreadyGone) {
            // closed by the manager after a transport failure
        }
    }

    /** Signals a CardID change detected inside the session lock. */
    static final class CardSwappedException extends RuntimeException {
    }
}
