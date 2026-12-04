package org.example.smartlibrary.cardgateway.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.entity.CardOperationType;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.card.write.CardWriteJournal;
import org.example.smartlibrary.cardgateway.apdu.CardCommandException;
import org.example.smartlibrary.cardgateway.apdu.CardRejection;
import org.example.smartlibrary.cardgateway.apdu.StatusWordMapper;
import org.example.smartlibrary.cardgateway.apdu.StatusWords;
import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.CardSecret;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.codec.LibraryApdus;
import org.example.smartlibrary.cardgateway.codec.MalformedCardResponseException;
import org.example.smartlibrary.cardgateway.dto.CardPhotoUploadResponse;
import org.example.smartlibrary.cardgateway.dto.CardProfileResponse;
import org.example.smartlibrary.cardgateway.dto.UnblockCardResponse;
import org.example.smartlibrary.cardgateway.dto.UpdateCardProfileRequest;
import org.example.smartlibrary.cardgateway.dto.UpdateCardProfileResponse;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.common.api.FieldViolation;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * M3 card-session commands after CHANGE_PIN: UNBLOCK (2C), SET_INFO (31), SET_PHOTO (33), GET_PHOTO (32).
 *
 * <p>Every call is ONE exclusive unit on the open session (no SELECT, nothing held between requests): GET_STATUS
 * first (same card as the session, chip state), then the chip's CardID must be a library card in MySQL, then the
 * command(s). Writes are journaled in {@code card_operations} ({@link CardWriteJournal}): IN_FLIGHT is committed before
 * the first write APDU; a non-9000 status word is FAILED (the applet changes nothing on a refusal), a lost response
 * is UNKNOWN ({@code CARD_WRITE_UNKNOWN}) and is never resent. After a 9000 the result is read back from the chip in the
 * same unit. PIN, PUK, profile text and photo bytes are wiped where possible and never logged, stored or journaled.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CardWriteService {

    public static final int MAX_PHOTO_BYTES = 3072;
    static final int FULL_NAME_BYTES = 48;
    static final int CLASS_BYTES = 32;
    static final LocalDate MIN_BIRTH_DATE = LocalDate.of(1900, 1, 1);
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final CardSessionManager sessions;
    private final CardGateway gateway;
    private final CardRepository cardRepository;
    private final CardWriteJournal journal;
    private final Clock clock;

    // ---------------------------------------------------------------------------------------------------------------
    // UNBLOCK (2C)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * UNBLOCK with the PUK: sets the new PIN (3 tries) and ends the card's PIN session. Allowed on an ACTIVE or
     * PIN-blocked card, refused on BLANK/DESTROYED without sending anything. A wrong PUK costs one of the PUK tries;
     * the last one destroys the card (applet rule). Never retried.
     */
    public UnblockCardResponse unblock(String sessionId, String username, long actorUserId, char[] puk, char[] newPin) {
        try (CardSecret pukSecret = CardSecret.puk(puk); CardSecret pinSecret = CardSecret.pin(newPin)) {
            Write w = new Write(CardOperationType.UNBLOCK);
            ChipStatus after = run(sessionId, username, w, (apdu, view, before) -> {
                switch (before.state()) {
                    case BLANK -> throw new BusinessException(ErrorCode.CARD_NOT_ISSUED);
                    case DESTROYED -> throw destroyed();
                    case ACTIVE, PIN_BLOCKED -> { }
                }
                if (before.pukTriesLeft() == 0) {
                    throw destroyed();
                }
                w.card = requireActiveCard(before.cardUid());
                view.clearPinVerified();   // UNBLOCK ends the PIN session whatever its outcome
                w.operationId = journal.begin(w.card.getId(), actorUserId, w.type);
                int sw = w.send(() -> gateway.unblock(apdu, pukSecret, pinSecret));
                if (sw != StatusWords.SUCCESS) {
                    throw reject(w, sw, unblockRejection(sw));
                }
                return readBack(w, () -> gateway.readStatus(apdu));
            });
            finishSucceeded(w, after);
            log.info("Card session {}: card {} unblocked with the PUK (operation {})", sessionId, w.cardUid,
                    w.operationId);
            return new UnblockCardResponse(true, w.operationId, w.cardUid, w.card.getId(),
                    after == null ? null : after.state(), after == null ? null : after.pinTriesLeft(),
                    after == null ? null : after.pukTriesLeft(), false, clock.instant());
        } finally {
            Arrays.fill(puk, '\0');
            Arrays.fill(newPin, '\0');
        }
    }

    private static BusinessException unblockRejection(int sw) {
        return switch (StatusWordMapper.classify(sw)) {
            case WRONG_SECRET -> new BusinessException(ErrorCode.CARD_PUK_INCORRECT,
                    ErrorCode.CARD_PUK_INCORRECT.getDefaultMessage(), Map.of("pukTriesLeft", StatusWords.remainingTries(sw)));
            case AUTH_BLOCKED -> destroyed();
            case CONDITIONS_NOT_SATISFIED -> new BusinessException(ErrorCode.CARD_NOT_ISSUED);
            default -> commandRejected("UNBLOCK", sw, Map.of());
        };
    }

    private static BusinessException destroyed() {
        return new BusinessException(ErrorCode.CARD_DESTROYED, ErrorCode.CARD_DESTROYED.getDefaultMessage(),
                Map.of("pukTriesLeft", 0));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // SET_INFO (31)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * PATCH the chip profile after VERIFY_PIN on this session: GET_INFO (current values) → merge the fields present →
     * SET_INFO (84 bytes, studentCode/expiry untouched) → GET_INFO read-back must equal the merged profile. On success the
     * student's MySQL row gets the same changed fields, in the transaction that records the operation SUCCEEDED.
     */
    public UpdateCardProfileResponse updateProfile(String sessionId, String username, long actorUserId,
                                                   UpdateCardProfileRequest request) {
        ProfileChange change = validate(request);
        record Outcome(CardProfile target, CardProfile after) {
        }
        Write w = new Write(CardOperationType.SET_INFO);
        Outcome outcome = run(sessionId, username, w, (apdu, view, before) -> {
            requireActiveChip(before);
            requirePinSession(view);
            w.card = requireActiveCard(before.cardUid());
            CardProfile current = withPinSession(view, () -> gateway.readProfile(apdu));
            CardProfile target = change.applyTo(current);
            if (target.birthDate() == null) {
                throw notEncodable(List.of(new FieldViolation("dateOfBirth",
                        "the card has no birth date; provide dateOfBirth")));
            }
            w.operationId = journal.begin(w.card.getId(), actorUserId, w.type);
            int sw = w.send(() -> gateway.setInfo(apdu, target.fullName(), target.birthDate(), target.classDepartment()));
            if (sw != StatusWords.SUCCESS) {
                throw reject(w, sw, writeRejection("SET_INFO", sw, view, Map.of()));
            }
            return new Outcome(target, readBack(w, () -> gateway.readProfile(apdu)));
        });
        if (outcome.after() != null && !sameProfile(outcome.target(), outcome.after())) {
            safely(() -> journal.markUnknown(w.operationId, "SET_INFO 9000 but GET_INFO read-back differs"));
            log.error("Card session {}: SET_INFO 9000 but the read-back differs (operation {})", sessionId,
                    w.operationId);
            throw new BusinessException(ErrorCode.CARD_WRITE_VERIFY_FAILED,
                    ErrorCode.CARD_WRITE_VERIFY_FAILED.getDefaultMessage(), details(w));
        }
        boolean synced = true;
        try {
            journal.succeedSetInfo(w.operationId, w.card.getStudentId(), change.fullName(), change.dateOfBirth(),
                    change.classDepartment());
        } catch (RuntimeException dbFailure) {
            synced = false;
            log.error("Card session {}: SET_INFO applied on the card but MySQL was not updated (operation {})",
                    sessionId, w.operationId, dbFailure);
            safely(() -> journal.succeed(w.operationId, null));
        }
        closeIfReadBackLost(sessionId, username, w);
        CardProfile shown = outcome.after() != null ? outcome.after() : outcome.target();
        log.info("Card session {}: profile updated on card {} (operation {}, verified={})", sessionId, w.cardUid,
                w.operationId, outcome.after() != null);
        return new UpdateCardProfileResponse(true, w.operationId, w.card.getId(), outcome.after() != null, synced,
                new CardProfileResponse(w.cardUid, shown.studentCode(), shown.fullName(), shown.birthDate(),
                        shown.classDepartment(), shown.expiryDate(), CardProfileResponse.SOURCE_CHIP, clock.instant()));
    }

    /** Fields to change, NFC-normalised and checked against the chip byte limits before any APDU. */
    record ProfileChange(String fullName, LocalDate dateOfBirth, String classDepartment) {

        CardProfile applyTo(CardProfile current) {
            return new CardProfile(current.studentCode(),
                    fullName != null ? fullName : current.fullName(),
                    dateOfBirth != null ? dateOfBirth : current.birthDate(),
                    classDepartment != null ? classDepartment : current.classDepartment(),
                    current.expiryDate());
        }
    }

    private ProfileChange validate(UpdateCardProfileRequest request) {
        if (request == null || (request.fullName() == null && request.dateOfBirth() == null
                && request.classDepartment() == null)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.getDefaultMessage(),
                    Map.of(), List.of(new FieldViolation("profile",
                    "provide at least one of fullName, dateOfBirth, classDepartment")));
        }
        List<FieldViolation> errors = new ArrayList<>();
        String fullName = text("fullName", request.fullName(), FULL_NAME_BYTES, true, errors);
        String classDepartment = text("classDepartment", request.classDepartment(), CLASS_BYTES, false, errors);
        LocalDate dob = request.dateOfBirth();
        LocalDate today = LocalDate.now(clock.withZone(ZONE));
        if (dob != null && (dob.isBefore(MIN_BIRTH_DATE) || dob.isAfter(today))) {
            errors.add(new FieldViolation("dateOfBirth", "must be between " + MIN_BIRTH_DATE + " and today"));
        }
        if (!errors.isEmpty()) {
            throw notEncodable(errors);
        }
        return new ProfileChange(fullName, dob, classDepartment);
    }

    /** null → not changed. Otherwise NFC + strip, no NUL (the padding byte), at most {@code maxBytes} UTF-8 bytes. */
    private static String text(String field, String value, int maxBytes, boolean required, List<FieldViolation> errors) {
        if (value == null) {
            return null;
        }
        String normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (normalized.isEmpty() && required) {
            errors.add(new FieldViolation(field, "must not be blank"));
            return null;
        }
        if (normalized.indexOf('\0') >= 0) {
            errors.add(new FieldViolation(field, "must not contain the NUL character"));
            return null;
        }
        int bytes = normalized.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > maxBytes) {
            errors.add(new FieldViolation(field, "must be at most " + maxBytes + " UTF-8 bytes (Unicode NFC), got "
                    + bytes));
            return null;
        }
        return normalized;
    }

    private static BusinessException notEncodable(List<FieldViolation> errors) {
        return new BusinessException(ErrorCode.CARD_PROFILE_NOT_ENCODABLE,
                ErrorCode.CARD_PROFILE_NOT_ENCODABLE.getDefaultMessage(), Map.of(), errors);
    }

    private static boolean sameProfile(CardProfile expected, CardProfile actual) {
        return Objects.equals(expected.studentCode(), actual.studentCode())
                && Objects.equals(expected.fullName(), actual.fullName())
                && Objects.equals(expected.birthDate(), actual.birthDate())
                && Objects.equals(emptyToNull(expected.classDepartment()), emptyToNull(actual.classDepartment()))
                && Objects.equals(expected.expiryDate(), actual.expiryDate());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // SET_PHOTO (33) / GET_PHOTO (32)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Writes a JPEG (1..3072 bytes) after VERIFY_PIN on this session: payload {@code [length:2 BE][jpeg]} in blocks of
     * 240 bytes, indices 0..12, sent in order in one exclusive unit, each needing 9000. Block 0 invalidates the photo
     * on the chip until the last block is written, so a failure after block 0 leaves the card WITHOUT a photo (reported
     * as {@code chipPhoto=NONE}); upload again from the start. Then the whole image is read back and compared.
     */
    public CardPhotoUploadResponse putPhoto(String sessionId, String username, long actorUserId, byte[] jpeg) {
        validateJpeg(jpeg);
        byte[] payload = new byte[jpeg.length + 2];
        payload[0] = (byte) (jpeg.length >> 8);
        payload[1] = (byte) jpeg.length;
        System.arraycopy(jpeg, 0, payload, 2, jpeg.length);
        int blocks = (payload.length + LibraryApdus.PHOTO_BLOCK_LENGTH - 1) / LibraryApdus.PHOTO_BLOCK_LENGTH;
        Write w = new Write(CardOperationType.SET_PHOTO);
        w.progress.put("totalBlocks", blocks);
        try {
            byte[] back = run(sessionId, username, w, (apdu, view, before) -> {
                requireActiveChip(before);
                requirePinSession(view);
                w.card = requireActiveCard(before.cardUid());
                w.operationId = journal.begin(w.card.getId(), actorUserId, w.type);
                for (int i = 0; i < blocks; i++) {
                    int from = i * LibraryApdus.PHOTO_BLOCK_LENGTH;
                    byte[] block = Arrays.copyOfRange(payload, from,
                            Math.min(payload.length, from + LibraryApdus.PHOTO_BLOCK_LENGTH));
                    int index = i;
                    w.progress.put("blocksAcknowledged", i);
                    int sw = w.send(() -> gateway.setPhotoBlock(apdu, index, block));
                    Arrays.fill(block, (byte) 0);
                    if (sw != StatusWords.SUCCESS) {
                        Map<String, Object> where = new LinkedHashMap<>();
                        where.put("block", i);
                        where.put("totalBlocks", blocks);
                        where.put("chipPhoto", i == 0 ? "UNCHANGED" : "NONE");
                        throw reject(w, sw, writeRejection("SET_PHOTO", sw, view, where));
                    }
                }
                w.progress.put("blocksAcknowledged", blocks);
                return readBack(w, () -> readPhoto(apdu));
            });
            if (back != null && !Arrays.equals(back, jpeg)) {
                safely(() -> journal.markUnknown(w.operationId, "SET_PHOTO 9000 but GET_PHOTO read-back differs"));
                log.error("Card session {}: SET_PHOTO read-back differs (operation {})", sessionId, w.operationId);
                throw new BusinessException(ErrorCode.CARD_WRITE_VERIFY_FAILED,
                        ErrorCode.CARD_WRITE_VERIFY_FAILED.getDefaultMessage(), details(w));
            }
            finishSucceeded(w, null);
            closeIfReadBackLost(sessionId, username, w);
            log.info("Card session {}: photo of {} bytes stored on card {} (operation {}, verified={})", sessionId,
                    jpeg.length, w.cardUid, w.operationId, back != null);
            return new CardPhotoUploadResponse(true, w.operationId, w.cardUid, w.card.getId(), jpeg.length, blocks,
                    sha256(jpeg), back != null, clock.instant());
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
    }

    /** The photo read from the chip now, after VERIFY_PIN on this session. Read-only, not journaled. */
    public record CardPhoto(byte[] jpeg, String cardUid, String sha256) {
        @Override
        public String toString() {
            return "CardPhoto[" + jpeg.length + " bytes]";
        }
    }

    public CardPhoto getPhoto(String sessionId, String username) {
        Write none = new Write(null);
        byte[] jpeg = run(sessionId, username, none, (apdu, view, status) -> {
            requireActiveChip(status);
            requirePinSession(view);
            requireRegisteredCard(status.cardUid());
            try {
                return readPhoto(apdu);
            } catch (CardCommandException rejected) {
                if (rejected.getRejection() == CardRejection.DATA_NOT_FOUND) {
                    throw new BusinessException(ErrorCode.CARD_PHOTO_NOT_FOUND);
                }
                if (rejected.getRejection() == CardRejection.PIN_REQUIRED) {
                    view.clearPinVerified();
                    throw pinNotVerified();
                }
                throw rejected;
            }
        });
        return new CardPhoto(jpeg, none.cardUid, sha256(jpeg));
    }

    /**
     * GET_PHOTO block 0 gives {@code [length:2]} and the first bytes; the remaining blocks follow from the length. Every
     * block must have exactly the expected size, so a truncated or padded answer is {@code CARD_RESPONSE_INVALID}.
     */
    private byte[] readPhoto(ApduSession apdu) {
        byte[] first = gateway.readPhotoBlock(apdu, 0);
        if (first.length < 2) {
            throw new MalformedCardResponseException("GET_PHOTO", "block 0 shorter than the length header");
        }
        int length = ((first[0] & 0xFF) << 8) | (first[1] & 0xFF);
        if (length < 1 || length > MAX_PHOTO_BYTES) {
            throw new MalformedCardResponseException("GET_PHOTO", "image length " + length + " out of 1.." + MAX_PHOTO_BYTES);
        }
        int total = length + 2;
        int blocks = (total + LibraryApdus.PHOTO_BLOCK_LENGTH - 1) / LibraryApdus.PHOTO_BLOCK_LENGTH;
        ByteArrayOutputStream out = new ByteArrayOutputStream(total);
        for (int i = 0; i < blocks; i++) {
            byte[] block = i == 0 ? first : gateway.readPhotoBlock(apdu, i);
            int expected = Math.min(LibraryApdus.PHOTO_BLOCK_LENGTH, total - i * LibraryApdus.PHOTO_BLOCK_LENGTH);
            if (block.length != expected) {
                throw new MalformedCardResponseException("GET_PHOTO", expected, block.length);
            }
            out.write(block, 0, block.length);
        }
        byte[] all = out.toByteArray();
        return Arrays.copyOfRange(all, 2, all.length);
    }

    private static void validateJpeg(byte[] jpeg) {
        String reason = null;
        if (jpeg == null || jpeg.length == 0) {
            reason = "empty";
        } else if (jpeg.length > MAX_PHOTO_BYTES) {
            reason = "too large";
        } else if (jpeg.length < 4 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8 || (jpeg[2] & 0xFF) != 0xFF
                || (jpeg[jpeg.length - 2] & 0xFF) != 0xFF || (jpeg[jpeg.length - 1] & 0xFF) != 0xD9) {
            reason = "not a JPEG (must start with FFD8FF and end with FFD9)";
        }
        if (reason != null) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("sizeBytes", jpeg == null ? 0 : jpeg.length);
            details.put("maxBytes", MAX_PHOTO_BYTES);
            details.put("reason", reason);
            throw new BusinessException(ErrorCode.CARD_PHOTO_INVALID,
                    ErrorCode.CARD_PHOTO_INVALID.getDefaultMessage(), details);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Shared
    // ---------------------------------------------------------------------------------------------------------------

    /** What happened inside a unit; read after it returns or throws. */
    private static final class Write {
        final CardOperationType type;
        final Map<String, Object> progress = new LinkedHashMap<>();
        Card card;
        String cardUid;
        Long operationId;
        CardTransportException lost;
        RuntimeException readBackFailure;

        Write(CardOperationType type) {
            this.type = type;
        }

        /** Sends one write APDU; a transport failure is remembered (UNKNOWN or NOT_SENT) and rethrown. */
        int send(IntSupplier command) {
            try {
                return command.getAsInt();
            } catch (CardTransportException ex) {
                lost = ex;
                throw ex;
            }
        }
    }

    @FunctionalInterface
    private interface BoundWork<T> {
        T run(ApduSession apdu, CardSessionManager.SessionView view, ChipStatus status);
    }

    /**
     * One exclusive unit after a GET_STATUS proving the session still talks to its card (a different card closes the
     * session). Card failures are translated; a write whose response was lost becomes NOT_SENT (FAILED) or UNKNOWN.
     */
    private <T> T run(String sessionId, String username, Write w, BoundWork<T> work) {
        try {
            return CardErrors.translateRead(() -> sessions.use(sessionId, username, (apdu, view) -> {
                ChipStatus status = gateway.readStatus(apdu);
                if (view.cardUid() != null && !view.cardUid().equals(status.cardUid())) {
                    throw new CardSwappedException();
                }
                w.cardUid = status.cardUid();
                return work.run(apdu, view, status);
            }));
        } catch (CardSwappedException swapped) {
            closeQuietly(sessionId, username);
            throw new BusinessException(ErrorCode.CARD_MISMATCH, "The card in the reader changed; open a new session");
        } catch (BusinessException ex) {
            if (w.lost != null) {
                throw lost(sessionId, w, ex);
            }
            throw ex;
        }
    }

    /** No status word for a write APDU: NOT_SENT → FAILED (nothing reached the card); otherwise UNKNOWN. */
    private BusinessException lost(String sessionId, Write w, BusinessException translated) {
        Map<String, Object> details = details(w);
        if (w.lost.getDelivery() == CardTransportException.Delivery.NOT_SENT) {
            safely(() -> journal.failNotSent(w.operationId, w.type + " not sent: " + w.lost.getReason()));
            log.warn("Card session {}: {} not sent ({}), operation {} FAILED", sessionId, w.type, w.lost.getReason(),
                    w.operationId);
            if (w.type == CardOperationType.SET_PHOTO) {
                details.put("chipPhoto", Integer.valueOf(0).equals(w.progress.get("blocksAcknowledged"))
                        ? "UNCHANGED" : "NONE");
            } else {
                details.put("applied", false);
            }
            details.putAll(translated.getDetails());
            return new BusinessException(translated.getErrorCode(), translated.getMessage(), details);
        }
        safely(() -> journal.markUnknown(w.operationId, w.type + " sent, no status word: " + w.lost.getReason()));
        log.error("Card session {}: {} outcome UNKNOWN on card {} ({}), operation {}; not retried", sessionId, w.type,
                w.cardUid, w.lost.getReason(), w.operationId);
        details.put("outcome", "UNKNOWN");
        return new BusinessException(ErrorCode.CARD_WRITE_UNKNOWN, ErrorCode.CARD_WRITE_UNKNOWN.getDefaultMessage(),
                details);
    }

    /** Records FAILED (the applet changed nothing for this command) and returns the API error to throw. */
    private BusinessException reject(Write w, int sw, BusinessException mapped) {
        String hex = String.format("%04X", sw);
        String block = w.type == CardOperationType.SET_PHOTO ? " at block " + w.progress.get("blocksAcknowledged") : "";
        safely(() -> journal.failRejected(w.operationId, hex, w.type + " SW=" + hex + block + " ("
                + StatusWordMapper.classify(sw) + ")"));
        log.warn("{} rejected by the card: SW={}{} (operation {})", w.type, hex, block, w.operationId);
        Map<String, Object> details = new LinkedHashMap<>(mapped.getDetails());
        details.put("operationId", w.operationId);
        return new BusinessException(mapped.getErrorCode(), mapped.getMessage(), details, mapped.getFieldErrors());
    }

    /** SET_INFO / SET_PHOTO refusals. 6982: the card has no PIN session any more (backend flag cleared). */
    private static BusinessException writeRejection(String command, int sw, CardSessionManager.SessionView view,
                                                    Map<String, Object> where) {
        return switch (StatusWordMapper.classify(sw)) {
            case PIN_REQUIRED -> {
                view.clearPinVerified();
                yield new BusinessException(ErrorCode.CARD_PIN_NOT_VERIFIED,
                        "The card has no PIN session any more; verify the PIN again", where);
            }
            case AUTH_BLOCKED -> destroyed();
            case NOT_ENOUGH_MEMORY -> new BusinessException(ErrorCode.CARD_PHOTO_INVALID,
                    "The card refused the photo size", where);
            default -> commandRejected(command, sw, where);
        };
    }

    private static BusinessException commandRejected(String command, int sw, Map<String, Object> where) {
        String hex = String.format("%04X", sw);
        Map<String, Object> details = new LinkedHashMap<>(where);
        details.put("sw", hex);
        return new BusinessException(ErrorCode.CARD_COMMAND_REJECTED,
                ErrorCode.CARD_COMMAND_REJECTED.getDefaultMessage() + " (" + command + ", SW=" + hex + ")", details);
    }

    private void finishSucceeded(Write w, ChipStatus chip) {
        try {
            journal.succeed(w.operationId, chip);
        } catch (RuntimeException dbFailure) {
            // The chip IS changed; only the journal is behind (operation stays IN_FLIGHT). Never undo or resend.
            log.error("Card operation {}: {} applied (9000) but the journal could not be updated", w.operationId,
                    w.type, dbFailure);
        }
    }

    /** Read after a 9000: a failure does not undo the write, it only leaves the result unverified. */
    private static <T> T readBack(Write w, Supplier<T> read) {
        try {
            return read.get();
        } catch (CardCommandException | MalformedCardResponseException | CardTransportException ex) {
            w.readBackFailure = ex;
            log.warn("{} 9000, read-back failed: {}", w.type, ex.getClass().getSimpleName());
            return null;
        }
    }

    private void closeIfReadBackLost(String sessionId, String username, Write w) {
        if (w.readBackFailure instanceof CardTransportException) {
            closeQuietly(sessionId, username);
        }
    }

    private static Map<String, Object> details(Write w) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("operationId", w.operationId);
        details.put("operation", w.type == null ? null : w.type.name());
        details.put("cardUid", w.cardUid);
        details.put("cardId", w.card == null ? null : w.card.getId());
        details.putAll(w.progress);
        return details;
    }

    private static void requireActiveChip(ChipStatus status) {
        switch (status.state()) {
            case BLANK -> throw new BusinessException(ErrorCode.CARD_NOT_ISSUED);
            case PIN_BLOCKED -> throw new BusinessException(ErrorCode.CARD_PIN_BLOCKED,
                    ErrorCode.CARD_PIN_BLOCKED.getDefaultMessage(), Map.of("pinTriesLeft", 0));
            case DESTROYED -> throw destroyed();
            case ACTIVE -> { }
        }
    }

    private static void requirePinSession(CardSessionManager.SessionView view) {
        if (!view.pinVerified()) {
            throw new BusinessException(ErrorCode.CARD_PIN_NOT_VERIFIED);
        }
    }

    private static BusinessException pinNotVerified() {
        return new BusinessException(ErrorCode.CARD_PIN_NOT_VERIFIED,
                "The card has no PIN session any more; verify the PIN again");
    }

    /** A protected read whose 6982 means the card lost its PIN session: clear the backend flag too. */
    private static <T> T withPinSession(CardSessionManager.SessionView view, Supplier<T> read) {
        try {
            return read.get();
        } catch (CardCommandException rejected) {
            if (rejected.getRejection() == CardRejection.PIN_REQUIRED) {
                view.clearPinVerified();
                throw pinNotVerified();
            }
            throw rejected;
        }
    }

    /** Writes: the chip's CardID must be an ISSUED, ACTIVE library card. Short read, no APDU, no transaction held. */
    private Card requireActiveCard(String cardUid) {
        Card card = requireRegisteredCard(cardUid);
        if (card.getIssuanceStatus() != CardIssuanceStatus.ISSUED
                || card.getManagementStatus() != CardManagementStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.CARD_NOT_ACTIVE, ErrorCode.CARD_NOT_ACTIVE.getDefaultMessage(),
                    Map.of("cardId", card.getId(), "issuanceStatus", card.getIssuanceStatus().name(),
                            "managementStatus", card.getManagementStatus().name()));
        }
        return card;
    }

    private Card requireRegisteredCard(String cardUid) {
        return cardRepository.findByCardUid(cardUid)
                .orElseThrow(() -> new BusinessException(ErrorCode.CARD_NOT_REGISTERED,
                        ErrorCode.CARD_NOT_REGISTERED.getDefaultMessage(), Map.of("cardUid", cardUid)));
    }

    private static void safely(Runnable journalUpdate) {
        try {
            journalUpdate.run();
        } catch (RuntimeException dbFailure) {
            log.error("Could not update the card operation journal", dbFailure);
        }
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
