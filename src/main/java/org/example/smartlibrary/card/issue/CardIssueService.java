package org.example.smartlibrary.card.issue;

import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardOperationType;
import org.example.smartlibrary.card.issue.IssueCardResponse.PukDelivery;
import org.example.smartlibrary.card.issue.IssueJournal.View;
import org.example.smartlibrary.cardgateway.apdu.CardCommandException;
import org.example.smartlibrary.cardgateway.apdu.StatusWordMapper;
import org.example.smartlibrary.cardgateway.apdu.StatusWords;
import org.example.smartlibrary.cardgateway.codec.CardSecret;
import org.example.smartlibrary.cardgateway.codec.ChipState;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.codec.IssuePolicy;
import org.example.smartlibrary.cardgateway.codec.MalformedCardResponseException;
import org.example.smartlibrary.cardgateway.service.CardErrors;
import org.example.smartlibrary.cardgateway.service.CardGateway;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ISSUE_CARD use case (Master Spec §9.3), on a card session the ADMIN opened on a BLANK card:
 * <ol>
 *   <li>validate (student, profile bytes, no current card, session owner) and read GET_STATUS: must be BLANK —
 *       nothing is journaled if any of this fails;</li>
 *   <li>DB tx: card PENDING (new CardID) + operation PREPARED; generate the PUK;</li>
 *   <li>one PC/SC exclusive unit: GET_STATUS (still BLANK) → DB tx IN_FLIGHT → ISSUE_CARD → GET_STATUS read-back;</li>
 *   <li>DB tx: SUCCEEDED/ISSUED (9000), FAILED (error SW, or not sent) or UNKNOWN (no status word after the
 *       command may have reached the card).</li>
 * </ol>
 * No DB transaction is open during card I/O and the card is never assumed rolled back. ISSUE_CARD is sent at most
 * once per operation: a retry with the same {@code idempotencyKey} replays the journaled result, UNKNOWN is settled
 * only by {@link #reconcile} (GET_STATUS), never by resending.
 *
 * <p>Single backend instance assumed: "in progress" is tracked in memory per idempotency key.
 */
@Slf4j
@Service
public class CardIssueService {

    private static final IssuePolicy POLICY = IssuePolicy.DEFAULT;

    private final IssueJournal journal;
    private final CardSessionManager sessions;
    private final CardGateway gateway;
    private final StudentRepository students;
    private final PukGenerator pukGenerator;
    private final PukEscrow escrow;
    private final CardIssueProperties properties;
    private final Clock clock;
    private final Set<String> inProgress = ConcurrentHashMap.newKeySet();

    public CardIssueService(IssueJournal journal, CardSessionManager sessions, CardGateway gateway,
                            StudentRepository students, PukGenerator pukGenerator, PukEscrow escrow,
                            CardIssueProperties properties, Clock clock) {
        this.journal = journal;
        this.sessions = sessions;
        this.gateway = gateway;
        this.students = students;
        this.pukGenerator = pukGenerator;
        this.escrow = escrow;
        this.properties = properties;
        this.clock = clock;
    }

    /** First issue (201) or replay of the same idempotency key (200, {@code replayed=true}). Wipes {@code request.pin()}. */
    public IssueCardResponse issue(IssueCardRequest request, long actorUserId, String username) {
        try {
            claim(request.idempotencyKey());
            try {
                var existing = journal.findByKey(request.idempotencyKey());
                if (existing.isPresent()) {
                    return replay(existing.get(), request, actorUserId);
                }
                return issueNew(request, actorUserId, username);
            } finally {
                inProgress.remove(request.idempotencyKey());
            }
        } finally {
            Arrays.fill(request.pin(), '\0');
        }
    }

    /**
     * Settles an UNKNOWN (or interrupted IN_FLIGHT) issue by reading GET_STATUS through {@code sessionId}. Sends no
     * write command. Already-settled operations are returned as they are.
     */
    public IssueCardResponse reconcile(long operationId, ReconcileIssueRequest request, long actorUserId,
                                       String username) {
        View view = journal.load(operationId);
        if (view.type() != CardOperationType.ISSUE_CARD) {
            throw new BusinessException(ErrorCode.CARD_OPERATION_NOT_FOUND);
        }
        claim(view.idempotencyKey());
        try {
            view = settleAbandoned(journal.load(operationId));
            switch (view.status()) {
                case SUCCEEDED, RECONCILED -> {
                    return response(view, true, puk(view, actorUserId), List.of(), null);
                }
                case FAILED -> throw failed(view);
                default -> { }   // UNKNOWN: read the card below
            }
            ChipStatus observed = CardErrors.translateRead(() ->
                    sessions.use(request.sessionId(), username, (apdu, session) -> gateway.readStatus(apdu)));
            if (observed.state() != ChipState.BLANK && view.cardUid().equals(observed.cardUid())) {
                View settled = journal.reconcileApplied(operationId, observed);
                log.info("Card operation {} reconciled: ISSUE_CARD applied (card {})", operationId, settled.cardUid());
                return response(settled, true, puk(settled, actorUserId), List.of(), chip(observed));
            }
            if (observed.state() == ChipState.BLANK) {
                if (!request.confirmed()) {
                    throw new BusinessException(ErrorCode.RECONCILIATION_CONFIRMATION_REQUIRED,
                            ErrorCode.RECONCILIATION_CONFIRMATION_REQUIRED.getDefaultMessage(),
                            Map.of("operationId", operationId));
                }
                View settled = journal.reconcileNotApplied(operationId, observed);
                escrow.discard(operationId);
                log.info("Card operation {} reconciled: ISSUE_CARD not applied (card still blank)", operationId);
                return response(settled, true, null, List.of(), chip(observed));
            }
            throw new BusinessException(ErrorCode.CARD_MISMATCH,
                    "The card in the reader is not the card of this operation", Map.of("operationId", operationId));
        } finally {
            inProgress.remove(view.idempotencyKey());
        }
    }

    private IssueCardResponse issueNew(IssueCardRequest request, long actorUserId, String username) {
        LocalDate expiresOn = validateExpiry(request.expiresOn());
        Student student = students.findById(request.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.STUDENT_NOT_FOUND));
        IssueProfiles.Draft draft = IssueProfiles.build(student, expiresOn);
        sessions.readerName(request.sessionId(), username);   // 404 for a missing or foreign session, no APDU
        if (journal.studentHasCurrentCard(student.getId())) {
            throw new BusinessException(ErrorCode.STUDENT_ALREADY_HAS_CARD);
        }
        // Fail fast, before any journal row: the card must be BLANK. Re-checked inside the issue unit below.
        ChipStatus before = CardErrors.translateRead(() ->
                sessions.use(request.sessionId(), username, (apdu, session) -> gateway.readStatus(apdu)));
        requireBlank(before);

        View prepared = journal.prepare(request.idempotencyKey(), student.getId(), actorUserId, expiresOn);
        char[] puk = pukGenerator.next();
        try (CardSecret pinSecret = CardSecret.pin(request.pin()); CardSecret pukSecret = CardSecret.puk(puk)) {
            escrow.hold(prepared.operationId(), actorUserId, puk);
            Attempt attempt = new Attempt();
            try {
                sessions.use(request.sessionId(), username, (apdu, session) -> {
                    requireBlank(gateway.readStatus(apdu));
                    journal.markInFlight(prepared.operationId());
                    attempt.sent = true;
                    session.clearPinVerified();
                    attempt.sw = gateway.issueCard(apdu, prepared.cardUid(), pinSecret, pukSecret, POLICY,
                            draft.profile());
                    if (attempt.sw == StatusWords.SUCCESS) {
                        try {
                            attempt.after = gateway.readStatus(apdu);
                        } catch (CardCommandException | MalformedCardResponseException readBackFailed) {
                            log.warn("Card operation {}: read-back after ISSUE_CARD 9000 failed: {}",
                                    prepared.operationId(), readBackFailed.getMessage());
                        }
                        if (matches(attempt.after, prepared.cardUid())) {
                            session.bindCardUid(prepared.cardUid());
                        }
                    }
                    return null;
                });
            } catch (RuntimeException ex) {
                return onException(prepared, attempt, ex, draft, actorUserId, puk);
            }
            return onStatusWord(prepared, attempt, draft, actorUserId, puk, request.sessionId(), username);
        } finally {
            Arrays.fill(puk, '\0');
        }
    }

    /** The unit returned normally, so ISSUE_CARD was sent and a status word came back. */
    private IssueCardResponse onStatusWord(View prepared, Attempt attempt, IssueProfiles.Draft draft,
                                           long actorUserId, char[] puk, String sessionId, String username) {
        long opId = prepared.operationId();
        if (attempt.sw != StatusWords.SUCCESS) {
            String sw = String.format("%04X", attempt.sw);
            journal.failRejected(opId, sw, "ISSUE_CARD SW=" + sw + " (" + StatusWordMapper.classify(attempt.sw) + ")");
            escrow.discard(opId);
            log.warn("Card operation {}: ISSUE_CARD rejected by the card, SW={}", opId, sw);
            Map<String, Object> details = Map.of("operationId", opId, "sw", sw);
            if (attempt.sw == StatusWords.CONDITIONS_NOT_SATISFIED) {
                throw new BusinessException(ErrorCode.CARD_NOT_BLANK, "The card refused ISSUE_CARD: not blank", details);
            }
            throw new BusinessException(ErrorCode.CARD_COMMAND_REJECTED,
                    ErrorCode.CARD_COMMAND_REJECTED.getDefaultMessage() + " (ISSUE_CARD, SW=" + sw + ")", details);
        }
        if (attempt.after != null && !matches(attempt.after, prepared.cardUid())) {
            // 9000 but the chip does not show ACTIVE with our CardID: do not guess, keep the slot and reconcile.
            markUnknown(opId, "ISSUE_CARD 9000 but read-back shows state " + attempt.after.state()
                    + " and another CardID");
            closeQuietly(sessionId, username);
            throw unknown(prepared);
        }
        return succeed(prepared, attempt.after, draft, actorUserId, puk);
    }

    private IssueCardResponse onException(View prepared, Attempt attempt, RuntimeException ex,
                                          IssueProfiles.Draft draft, long actorUserId, char[] puk) {
        long opId = prepared.operationId();
        if (attempt.sw != null && attempt.sw == StatusWords.SUCCESS) {
            // 9000 received, only the read-back was lost: the issue IS applied.
            log.warn("Card operation {}: ISSUE_CARD 9000, read-back lost ({})", opId, describe(ex));
            return succeed(prepared, null, draft, actorUserId, puk);
        }
        boolean mayHaveReachedCard = attempt.sent
                && !(ex instanceof CardTransportException transport
                     && transport.getDelivery() == CardTransportException.Delivery.NOT_SENT);
        if (mayHaveReachedCard) {
            markUnknown(opId, "ISSUE_CARD sent, no status word: " + describe(ex));
            log.error("Card operation {}: ISSUE_CARD outcome UNKNOWN ({}); reconcile with GET_STATUS, do not resend",
                    opId, describe(ex));
            throw unknown(prepared);
        }
        journal.failNotSent(opId, describe(ex));
        escrow.discard(opId);
        log.info("Card operation {}: ISSUE_CARD not sent ({})", opId, describe(ex));
        if (ex instanceof BusinessException business) {
            throw withOperation(business, opId);
        }
        try {
            CardErrors.translateRead(() -> {
                throw ex;
            });
        } catch (BusinessException translated) {
            throw withOperation(translated, opId);
        }
        throw ex;
    }

    private IssueCardResponse succeed(View prepared, ChipStatus after, IssueProfiles.Draft draft, long actorUserId,
                                      char[] puk) {
        View done;
        try {
            done = journal.succeed(prepared.operationId(), after);
        } catch (RuntimeException dbFailure) {
            // The chip IS issued; only the journal update failed. The operation stays IN_FLIGHT, which a replay turns
            // into UNKNOWN for reconciliation. The PUK stays in the replay window.
            log.error("Card operation {}: ISSUE_CARD applied (9000) but the journal could not be updated",
                    prepared.operationId(), dbFailure);
            throw unknown(prepared);
        }
        log.info("Card operation {}: card {} issued to student {}", done.operationId(), done.cardUid(),
                done.studentId());
        return response(done, false, new String(puk), draft.truncatedFields(), chip(after));
    }

    private IssueCardResponse replay(View view, IssueCardRequest request, long actorUserId) {
        if (view.type() != CardOperationType.ISSUE_CARD || view.actorUserId() != actorUserId
                || view.studentId() != request.studentId() || !Objects.equals(view.expiresOn(), request.expiresOn())) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        view = settleAbandoned(view);
        return switch (view.status()) {
            case SUCCEEDED, RECONCILED -> response(view, true, puk(view, actorUserId), List.of(), null);
            case FAILED -> throw failed(view);
            default -> throw unknown(view);
        };
    }

    /**
     * Called while holding the key's claim, so a PREPARED/IN_FLIGHT operation has no live request: PREPARED never
     * left the backend (→ FAILED NOT_SENT); IN_FLIGHT may have reached the card (→ UNKNOWN).
     */
    private View settleAbandoned(View view) {
        return switch (view.status()) {
            case PREPARED -> {
                escrow.discard(view.operationId());
                yield journal.failNotSent(view.operationId(), "request ended before ISSUE_CARD was sent");
            }
            case IN_FLIGHT -> journal.markUnknown(view.operationId(),
                    "request ended after ISSUE_CARD may have been sent");
            default -> view;
        };
    }

    private void markUnknown(long operationId, String reason) {
        try {
            journal.markUnknown(operationId, reason);
        } catch (RuntimeException dbFailure) {
            log.error("Card operation {}: could not record UNKNOWN (stays IN_FLIGHT, a replay will mark it)",
                    operationId, dbFailure);
        }
    }

    private LocalDate validateExpiry(LocalDate expiresOn) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (!expiresOn.isAfter(today) || expiresOn.isAfter(today.plusYears(properties.maxValidityYears()))) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "expiresOn must be after today and at most " + properties.maxValidityYears() + " years ahead");
        }
        return expiresOn;
    }

    private void claim(String idempotencyKey) {
        if (!inProgress.add(idempotencyKey)) {
            throw new BusinessException(ErrorCode.CARD_OPERATION_IN_PROGRESS);
        }
    }

    private static void requireBlank(ChipStatus status) {
        if (status.state() != ChipState.BLANK) {
            throw new BusinessException(ErrorCode.CARD_NOT_BLANK,
                    "The card in the reader is " + status.state() + ", not BLANK");
        }
    }

    private static boolean matches(ChipStatus status, String cardUid) {
        return status != null && status.state() != ChipState.BLANK && cardUid.equals(status.cardUid());
    }

    private String puk(View view, long actorUserId) {
        return escrow.peek(view.operationId(), actorUserId).orElse(null);
    }

    private IssueCardResponse response(View v, boolean replayed, String puk, List<String> truncated,
                                       IssueCardResponse.Chip chip) {
        PukDelivery delivery = v.issuanceStatus() != CardIssuanceStatus.ISSUED
                ? PukDelivery.NONE
                : puk == null ? PukDelivery.UNAVAILABLE : replayed ? PukDelivery.REPLAY : PukDelivery.FIRST;
        return new IssueCardResponse(v.operationId(), v.status(), v.cardId(), v.cardUid(), v.studentId(),
                v.issuanceStatus(), v.managementStatus(), v.expiresOn(), v.issuedAt(),
                delivery == PukDelivery.NONE ? null : puk, delivery, truncated, replayed, chip);
    }

    private IssueCardResponse.Chip chip(ChipStatus status) {
        return status == null ? null
                : new IssueCardResponse.Chip(status.state(), status.pinTriesLeft(), status.pukTriesLeft(),
                clock.instant());
    }

    private static BusinessException failed(View view) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("operationId", view.operationId());
        if (view.failureReason() != null) {
            details.put("failureReason", view.failureReason());
        }
        if (view.swHex() != null) {
            details.put("sw", view.swHex());
        }
        return new BusinessException(ErrorCode.CARD_OPERATION_FAILED,
                ErrorCode.CARD_OPERATION_FAILED.getDefaultMessage(), details);
    }

    private static BusinessException unknown(View view) {
        return new BusinessException(ErrorCode.CARD_OPERATION_UNKNOWN,
                ErrorCode.CARD_OPERATION_UNKNOWN.getDefaultMessage(),
                Map.of("operationId", view.operationId(), "cardId", view.cardId()));
    }

    private static BusinessException withOperation(BusinessException ex, long operationId) {
        Map<String, Object> details = new LinkedHashMap<>(ex.getDetails());
        details.put("operationId", operationId);
        return new BusinessException(ex.getErrorCode(), ex.getMessage(), details);
    }

    private void closeQuietly(String sessionId, String username) {
        try {
            sessions.close(sessionId, username);
        } catch (BusinessException alreadyGone) {
            // closed by the manager after a transport failure
        }
    }

    private static String describe(RuntimeException ex) {
        if (ex instanceof CardTransportException transport) {
            return transport.getReason() + "/" + transport.getDelivery();
        }
        if (ex instanceof BusinessException business) {
            return business.getErrorCode().name();
        }
        return ex.getClass().getSimpleName();
    }

    /** What happened inside the issue unit; read after it returns or throws. */
    private static final class Attempt {
        volatile boolean sent;
        volatile Integer sw;
        volatile ChipStatus after;
    }
}
