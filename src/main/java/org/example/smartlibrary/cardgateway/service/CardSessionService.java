package org.example.smartlibrary.cardgateway.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.cardgateway.codec.ChipState;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.dto.CardSessionResponse;
import org.example.smartlibrary.cardgateway.dto.ChipStatusResponse;
import org.example.smartlibrary.cardgateway.dto.OpenCardSessionRequest;
import org.example.smartlibrary.cardgateway.dto.VirtualReaderResponse;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.PcscProperties;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * Card Reader use case before PIN (Master Spec §9.2): open a session (SELECT + GET_STATUS), re-read the
 * status, close. Deliberately NOT @Transactional: APDU I/O happens with no DB connection held; the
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
        ChipStatus chip;
        try {
            chip = CardErrors.translateRead(() -> sessions.use(sessionId, username, (apdu, view) -> {
                ChipStatus status = gateway.readStatus(apdu);
                if (view.cardUid() != null && !view.cardUid().equals(status.cardUid())) {
                    throw new CardSwappedException();
                }
                return status;
            }));
        } catch (CardSwappedException ex) {
            // A different chip behind the same session: anything bound to it (PIN state) is void.
            closeQuietly(sessionId, username);
            throw new BusinessException(ErrorCode.CARD_MISMATCH, "The card in the reader changed; open a new session");
        }
        return toResponse(chip, lookup(chip));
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
