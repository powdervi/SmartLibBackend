package org.example.smartlibrary.card.issue;

import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.card.entity.CardOperationType;
import org.example.smartlibrary.card.issue.IssueJournal.View;
import org.example.smartlibrary.cardgateway.apdu.CardCommandException;
import org.example.smartlibrary.cardgateway.apdu.StatusWordMapper;
import org.example.smartlibrary.cardgateway.apdu.StatusWords;
import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.CardSecret;
import org.example.smartlibrary.cardgateway.codec.ChipState;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.codec.IssuePolicy;
import org.example.smartlibrary.cardgateway.codec.MalformedCardResponseException;
import org.example.smartlibrary.cardgateway.service.CardErrors;
import org.example.smartlibrary.cardgateway.service.CardGateway;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.common.api.FieldViolation;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ISSUE_CARD use case (Master Spec §9.3, REST contract M2 v1.0), on a card session the ADMIN opened on a BLANK card:
 * <ol>
 *   <li>validate (expiry, student profile bytes, session owner, no current card) and read GET_STATUS: must be BLANK —
 *       nothing is journaled if any of this fails;</li>
 *   <li>DB tx: card PENDING (new CardID) + operation PREPARED;</li>
 *   <li>one PC/SC exclusive unit: GET_STATUS (still BLANK) → DB tx IN_FLIGHT → ISSUE_CARD → GET_STATUS read-back;</li>
 *   <li>DB tx: SUCCEEDED/ISSUED (9000), FAILED (error SW, or not sent) or UNKNOWN (no status word after the
 *       command may have reached the card).</li>
 * </ol>
 * The PIN (student) and PUK (Android ADMIN app) come from the request (M2-D2), are wiped after use and are never
 * stored, logged or returned. No DB transaction is open during card I/O and the card is never assumed rolled back.
 * ISSUE_CARD is sent at most once per operation; UNKNOWN is settled only by {@link #reconcile} with evidence from
 * the chip (same CardID, not BLANK), never by resending (M2-D10).
 *
 * <p>Single backend instance assumed: "in progress" is tracked in memory per idempotency key.
 */
@Slf4j
@Service
public class CardIssueService {

    private final IssueJournal journal;
    private final CardSessionManager sessions;
    private final CardGateway gateway;
    private final StudentRepository students;
    private final CardIssueProperties properties;
    private final IssuePolicy policy;
    private final Clock clock;
    private final Set<String> inProgress = ConcurrentHashMap.newKeySet();

    public CardIssueService(IssueJournal journal, CardSessionManager sessions, CardGateway gateway,
                            StudentRepository students, CardIssueProperties properties, Clock clock) {
        this.journal = journal;
        this.sessions = sessions;
        this.gateway = gateway;
        this.students = students;
        this.properties = properties;
        this.policy = properties.policy().toIssuePolicy();
        this.clock = clock;
    }

    /** First issue (201) or replay of the same idempotency key (200, {@code replayed=true}). Wipes PIN and PUK. */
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
            Arrays.fill(request.puk(), '\0');
        }
    }

    /**
     * Settles an UNKNOWN (or interrupted IN_FLIGHT) issue by reading GET_STATUS through {@code sessionId}. Sends no
     * write command. Only a chip that is not BLANK and reports the operation's CardID settles it (RECONCILED).
     * Anything else (BLANK, another CardID) leaves it UNKNOWN: a blank card cannot prove it is the card that received
     * the command, so the student's slot is not freed and ISSUE_CARD is not resent (M2-D10).
     */
    public IssueCardResponse reconcile(long operationId, ReconcileIssueRequest request, String username) {
        View view = journal.load(operationId);
        if (view.type() != CardOperationType.ISSUE_CARD) {
            throw new BusinessException(ErrorCode.CARD_OPERATION_NOT_FOUND);
        }
        claim(view.idempotencyKey());
        try {
            view = settleAbandoned(journal.load(operationId));
            switch (view.status()) {
                case SUCCEEDED, RECONCILED -> {
                    return response(view, true, null);
                }
                case FAILED -> throw failed(view);
                default -> { }   // UNKNOWN: read the card below
            }
            ChipStatus observed = CardErrors.translateRead(() ->
                    sessions.use(request.sessionId(), username, (apdu, session) -> gateway.readStatus(apdu)));
            if (matches(observed, view.cardUid())) {
                View settled = journal.reconcileApplied(operationId, observed);
                log.info("Card operation {} reconciled: ISSUE_CARD applied (card {})", operationId, settled.cardUid());
                return response(settled, true, chip(observed));
            }
            String message = observed.state() == ChipState.BLANK
                    ? "The card is BLANK: it cannot be proven to be the card of this operation, which stays UNKNOWN"
                    : "The card in the reader is not the card of this operation, which stays UNKNOWN";
            throw new BusinessException(ErrorCode.CARD_MISMATCH, message,
                    Map.of("operationId", operationId, "observedState", observed.state().name()));
        } finally {
            inProgress.remove(view.idempotencyKey());
        }
    }

    private IssueCardResponse issueNew(IssueCardRequest request, long actorUserId, String username) {
        LocalDate today = LocalDate.now(clock.withZone(properties.zone()));
        LocalDate expiresOn = validateExpiry(request.expiresOn(), today);
        Student student = students.findById(request.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.STUDENT_NOT_FOUND));
        CardProfile profile = IssueProfiles.build(student, expiresOn, today);
        sessions.readerName(request.sessionId(), username);   // 404 for a missing or foreign session, no APDU
        if (journal.studentHasCurrentCard(student.getId())) {
            throw new BusinessException(ErrorCode.STUDENT_ALREADY_HAS_CARD);
        }
        // Fail fast, before any journal row: the card must be BLANK. Re-checked inside the issue unit below.
        ChipStatus before = CardErrors.translateRead(() ->
                sessions.use(request.sessionId(), username, (apdu, session) -> gateway.readStatus(apdu)));
        requireBlank(before);

        View prepared = journal.prepare(request.idempotencyKey(), student.getId(), actorUserId, expiresOn);
        try (CardSecret pin = CardSecret.pin(request.pin()); CardSecret puk = CardSecret.puk(request.puk())) {
            Attempt attempt = new Attempt();
            try {
                sessions.use(request.sessionId(), username, (apdu, session) -> {
                    requireBlank(gateway.readStatus(apdu));
                    journal.markInFlight(prepared.operationId());
                    attempt.sent = true;
                    session.clearPinVerified();
                    attempt.sw = gateway.issueCard(apdu, prepared.cardUid(), pin, puk, policy, profile);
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
                return onException(prepared, attempt, ex);
            }
            return onStatusWord(prepared, attempt, request.sessionId(), username);
        }
    }

    /** The unit returned normally, so ISSUE_CARD was sent and a status word came back. */
    private IssueCardResponse onStatusWord(View prepared, Attempt attempt, String sessionId, String username) {
        long opId = prepared.operationId();
        if (attempt.sw != StatusWords.SUCCESS) {
            String sw = String.format("%04X", attempt.sw);
            journal.failRejected(opId, sw, "ISSUE_CARD SW=" + sw + " (" + StatusWordMapper.classify(attempt.sw) + ")");
            log.warn("Card operation {}: ISSUE_CARD rejected by the card, SW={}", opId, sw);
            Map<String, Object> details = Map.of("operationId", opId, "sw", sw);
            if (attempt.sw == StatusWords.CONDITIONS_NOT_SATISFIED) {
                throw new BusinessException(ErrorCode.CARD_NOT_BLANK, "The card refused ISSUE_CARD: not blank", details);
            }
            throw new BusinessException(ErrorCode.CARD_COMMAND_REJECTED,
                    ErrorCode.CARD_COMMAND_REJECTED.getDefaultMessage() + " (ISSUE_CARD, SW=" + sw + ")", details);
        }
        if (attempt.after != null && !matches(attempt.after, prepared.cardUid())) {
            // 9000 but the chip does not show our CardID: do not guess, keep the slot and reconcile.
            markUnknown(opId, "ISSUE_CARD 9000 but read-back shows state " + attempt.after.state()
                    + " and another CardID");
            closeQuietly(sessionId, username);
            throw unknown(prepared);
        }
        return succeed(prepared, attempt.after);
    }

    private IssueCardResponse onException(View prepared, Attempt attempt, RuntimeException ex) {
        long opId = prepared.operationId();
        if (attempt.sw != null && attempt.sw == StatusWords.SUCCESS) {
            // 9000 received, only the read-back was lost: the issue IS applied.
            log.warn("Card operation {}: ISSUE_CARD 9000, read-back lost ({})", opId, describe(ex));
            return succeed(prepared, null);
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

    private IssueCardResponse succeed(View prepared, ChipStatus after) {
        View done;
        try {
            done = journal.succeed(prepared.operationId(), after);
        } catch (RuntimeException dbFailure) {
            // The chip IS issued; only the journal update failed. The operation stays IN_FLIGHT, which a replay turns
            // into UNKNOWN for reconciliation. The card is never assumed rolled back.
            log.error("Card operation {}: ISSUE_CARD applied (9000) but the journal could not be updated",
                    prepared.operationId(), dbFailure);
            throw unknown(prepared);
        }
        log.info("Card operation {}: card {} issued to student {}", done.operationId(), done.cardUid(),
                done.studentId());
        return response(done, false, chip(after));
    }

    private IssueCardResponse replay(View view, IssueCardRequest request, long actorUserId) {
        if (view.type() != CardOperationType.ISSUE_CARD || view.actorUserId() != actorUserId
                || view.studentId() != request.studentId() || !Objects.equals(view.expiresOn(), request.expiresOn())) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        view = settleAbandoned(view);
        return switch (view.status()) {
            case SUCCEEDED, RECONCILED -> response(view, true, null);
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
            case PREPARED -> journal.failNotSent(view.operationId(), "request ended before ISSUE_CARD was sent");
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

    /** M2-D7: after today and at most {@code maxValidityYears} ahead, both in the configured zone (Asia/Ho_Chi_Minh). */
    private LocalDate validateExpiry(LocalDate expiresOn, LocalDate today) {
        LocalDate latest = today.plusYears(properties.maxValidityYears());
        if (!expiresOn.isAfter(today) || expiresOn.isAfter(latest)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.getDefaultMessage(),
                    Map.of(), List.of(new FieldViolation("expiresOn",
                    "must be after " + today + " and not after " + latest + " (" + properties.zone() + ")")));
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

    /** Evidence that ISSUE_CARD of this operation is on the chip: not BLANK and the operation's CardID. */
    private static boolean matches(ChipStatus status, String cardUid) {
        return status != null && status.state() != ChipState.BLANK && cardUid.equals(status.cardUid());
    }

    private static IssueCardResponse response(View v, boolean replayed, IssueCardResponse.Chip chip) {
        return new IssueCardResponse(v.operationId(), v.status(), v.cardId(), v.cardUid(), v.studentId(),
                v.issuanceStatus(), v.managementStatus(), v.expiresOn(), v.issuedAt(), replayed, chip);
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
        return new BusinessException(ex.getErrorCode(), ex.getMessage(), details, ex.getFieldErrors());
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
