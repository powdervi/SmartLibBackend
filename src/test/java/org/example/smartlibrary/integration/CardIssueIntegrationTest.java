package org.example.smartlibrary.integration;

import org.example.smartlibrary.card.issue.CardIdGenerator;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Delivery;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.example.smartlibrary.support.FakeApduTransport;
import org.example.smartlibrary.support.FixedCardIdGenerator;
import org.example.smartlibrary.support.IntegrationTest;
import org.example.smartlibrary.support.TestData;
import org.example.smartlibrary.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /cards/issue and reconciliation over REST, with a FAKE transport (NOT the simulator) and the real MySQL test
 * schema (rolled back). Proves journal states, idempotent replay, "never resend ISSUE_CARD" and the 131-byte payload.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@Import(CardIssueIntegrationTest.FakeCardConfig.class)
class CardIssueIntegrationTest {

    private static final String ADMIN = "ci-admin";
    private static final String PIN = "908172";
    private static final String PUK = "56473829";
    private static final String UID = "A1B2C3D4E5F60718";
    private static final String UID2 = "B1B2C3D4E5F60719";
    private static final String BLANK = "00 03 05 0000000000000000 9000";
    private static final LocalDate EXPIRES = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusYears(4);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TestConfiguration
    static class FakeCardConfig {
        @Bean
        @Primary
        FakeApduTransport fakeApduTransport() {
            return new FakeApduTransport();
        }

        @Bean
        @Primary
        FixedCardIdGenerator fixedCardIdGenerator() {
            return new FixedCardIdGenerator();
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TestData data;
    @Autowired
    private ApduTransport transport;
    @Autowired
    private CardIdGenerator cardIds;
    @Autowired
    private CardSessionManager sessions;
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private JdbcTemplate jdbc;

    private FakeApduTransport fake;
    private User admin;
    private Student student;

    @BeforeEach
    void setUp() {
        sessions.closeAll();
        fake = (FakeApduTransport) transport;
        fake.reset();
        ((FixedCardIdGenerator) cardIds).reset();
        admin = data.admin(ADMIN);
        student = data.student("CI0001", "Trần Thị Bích Ngọc");
    }

    @Test
    void issue_onBlankCard_writesTheRequestPuk_journalsSucceeded_neverReturnsSecrets_andReplayNeverResends(CapturedOutput output) throws Exception {
        ((FixedCardIdGenerator) cardIds).willReturn(UID);
        String sessionId = openSession(BLANK);
        fake.respond(BLANK).respond(BLANK).respond("9000").respond(active(UID));

        JsonNode body = json(issue("key-success-0001", student.getId(), sessionId, PIN)
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.operationStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data.cardUid").value(UID))
                .andExpect(jsonPath("$.data.studentId").value(student.getId()))
                .andExpect(jsonPath("$.data.issuanceStatus").value("ISSUED"))
                .andExpect(jsonPath("$.data.managementStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.expiresOn").value(EXPIRES.toString()))
                .andExpect(jsonPath("$.data.puk").doesNotExist())
                .andExpect(jsonPath("$.data.pukDelivery").doesNotExist())
                .andExpect(jsonPath("$.data.truncatedFields").doesNotExist())
                .andExpect(jsonPath("$.data.replayed").value(false))
                .andExpect(jsonPath("$.data.chip.appletState").value("ACTIVE"))
                .andExpect(jsonPath("$.data.chip.pinTriesLeft").value(3)));
        long operationId = body.path("data").path("operationId").asLong();

        // One SELECT at open; the issue unit is GET_STATUS → ISSUE_CARD → GET_STATUS with no SELECT, in ONE exclusive unit.
        List<String> sent = fake.sentHex();
        assertThat(sent).hasSize(6);
        assertThat(sent.get(0)).isEqualTo("00A4040006F04C49420001");
        assertThat(sent.subList(1, 4)).containsOnly("800400000B");
        assertThat(sent.get(4)).startsWith("8001000083");
        assertThat(sent.get(5)).isEqualTo("800400000B");
        assertThat(fake.exclusiveLog()).containsExactly(
                "BEGIN", "APDU", "APDU", "END",          // open: SELECT + GET_STATUS
                "BEGIN", "APDU", "END",                  // fail-fast BLANK check
                "BEGIN", "APDU", "APDU", "APDU", "END"); // guard + ISSUE_CARD + read-back

        // 131-byte payload: CardID, PIN slot, the PUK from the request, default policy.
        byte[] apdu = HexFormat.of().parseHex(sent.get(4));
        assertThat(apdu).hasSize(5 + 131);
        byte[] payload = Arrays.copyOfRange(apdu, 5, apdu.length);
        assertThat(HexFormat.of().withUpperCase().formatHex(payload, 0, 8)).isEqualTo(UID);
        assertThat(payload[8]).isEqualTo((byte) 6);
        assertThat(new String(payload, 9, 6, StandardCharsets.US_ASCII)).isEqualTo(PIN);
        assertThat(new String(payload, 15, 8, StandardCharsets.US_ASCII)).isEqualTo(PUK);
        assertThat(HexFormat.of().withUpperCase().formatHex(payload, 23, 31)).isEqualTo("050E07D00000C350");

        Map<String, Object> op = jdbc.queryForMap("SELECT * FROM card_operations WHERE id = ?", operationId);
        assertThat(op).containsEntry("status", "SUCCEEDED").containsEntry("sw_hex", "9000")
                .containsEntry("operation_type", "ISSUE_CARD");
        assertThat(((Number) op.get("actor_user_id")).longValue()).isEqualTo(admin.getId());
        assertThat(op.get("started_at")).isNotNull();
        assertThat(op.get("completed_at")).isNotNull();
        Map<String, Object> card = jdbc.queryForMap("SELECT * FROM cards WHERE card_uid = ?", UID);
        assertThat(card).containsEntry("issuance_status", "ISSUED").containsEntry("management_status", "ACTIVE");
        assertThat(((Number) card.get("current_student_id")).longValue()).isEqualTo(student.getId());
        assertThat(((Number) card.get("applet_state")).intValue()).isEqualTo(1);
        assertThat(card.get("issued_at")).isNotNull();

        // The session is now bound to the issued CardID: status works and finds the new card in MySQL.
        fake.respond(active(UID));
        mvc.perform(get("/api/v1/card-sessions/{id}/status", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cardId").value(((Number) card.get("id")).longValue()));
        int sentBefore = fake.sentHex().size();

        // Lost response → client retries with the same key: same result, no secret, no APDU.
        issue("key-success-0001", student.getId(), sessionId, PIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.replayed").value(true))
                .andExpect(jsonPath("$.data.operationId").value(operationId))
                .andExpect(jsonPath("$.data.puk").doesNotExist());
        // Same key, different request (other student) or other ADMIN: refused.
        Student other = data.student("CI0002", "Other");
        issue("key-success-0001", other.getId(), sessionId, PIN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_KEY_REUSED"));
        data.admin("ci-admin-b");
        mvc.perform(post("/api/v1/cards/issue").with(httpBasic("ci-admin-b", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(issueJson("key-success-0001", student.getId(), sessionId, PIN, EXPIRES)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(fake.sentHex()).hasSize(sentBefore);

        // Student already has a current card → refused before any APDU or journal row.
        issue("key-success-0002", student.getId(), sessionId, PIN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STUDENT_ALREADY_HAS_CARD"));
        assertThat(fake.sentHex()).hasSize(sentBefore);

        assertThat(output.getAll()).doesNotContain(PIN).doesNotContain(PUK);
        assertThat(body.toString()).doesNotContain(PIN).doesNotContain(PUK);
    }

    @Test
    void cardNotBlank_isRefusedBeforeAnyJournalRowOrWrite() throws Exception {
        String sessionId = openSession(active("0102030405060708"));
        fake.respond(active("0102030405060708"));

        issue("key-notblank-01", student.getId(), sessionId, PIN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_BLANK"));

        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80010000"));
        assertThat(count("SELECT COUNT(*) FROM card_operations WHERE idempotency_key = 'key-notblank-01'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM cards WHERE student_id = " + student.getId())).isZero();
    }

    @Test
    void cardRejectsIssue_isFailedWithSw_slotIsFreed_replayReturnsTheFailure_newKeyCanIssue() throws Exception {
        ((FixedCardIdGenerator) cardIds).willReturn(UID, UID2);
        String sessionId = openSession(BLANK);
        fake.respond(BLANK).respond(BLANK).respond("6A80");

        long operationId = json(issue("key-reject-0001", student.getId(), sessionId, PIN)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_COMMAND_REJECTED"))
                .andExpect(jsonPath("$.error.details.sw").value("6A80")))
                .path("error").path("details").path("operationId").asLong();

        Map<String, Object> op = jdbc.queryForMap("SELECT * FROM card_operations WHERE id = ?", operationId);
        assertThat(op).containsEntry("status", "FAILED").containsEntry("sw_hex", "6A80");
        assertThat((String) op.get("failure_reason")).startsWith("REJECTED");
        assertThat(jdbc.queryForMap("SELECT * FROM cards WHERE card_uid = ?", UID))
                .containsEntry("issuance_status", "FAILED").containsEntry("current_student_id", null);

        issue("key-reject-0001", student.getId(), sessionId, PIN)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_OPERATION_FAILED"))
                .andExpect(jsonPath("$.error.details.sw").value("6A80"));

        fake.respond(BLANK).respond(BLANK).respond("9000").respond(active(UID2));
        issue("key-reject-0002", student.getId(), sessionId, PIN)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.cardUid").value(UID2));
        assertThat(fake.sentHex().stream().filter(hex -> hex.startsWith("80010000")).count()).isEqualTo(2);
    }

    @Test
    void lostResponse_isUnknown_neverResent_blocksTheStudent_andReconcileProvesApplied() throws Exception {
        ((FixedCardIdGenerator) cardIds).willReturn(UID);
        String sessionId = openSession(BLANK);
        fake.respond(BLANK).respond(BLANK)
                .failTransmit(new CardTransportException(Reason.TIMEOUT, Delivery.POSSIBLY_DELIVERED, "timeout", null));

        long operationId = json(issue("key-unknown-001", student.getId(), sessionId, PIN)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_OPERATION_UNKNOWN")))
                .path("error").path("details").path("operationId").asLong();

        assertThat(jdbc.queryForObject("SELECT status FROM card_operations WHERE id = ?", String.class, operationId))
                .isEqualTo("UNKNOWN");
        Map<String, Object> unknownCard = jdbc.queryForMap("SELECT * FROM cards WHERE card_uid = ?", UID);
        assertThat(unknownCard).containsEntry("issuance_status", "UNKNOWN");
        assertThat(((Number) unknownCard.get("current_student_id")).longValue()).isEqualTo(student.getId());
        assertThat(fake.allSessionsClosed()).as("session discarded after a lost response").isTrue();
        int sentBefore = fake.sentHex().size();

        // Retrying the same request never resends ISSUE_CARD.
        issue("key-unknown-001", student.getId(), sessionId, PIN)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_OPERATION_UNKNOWN"))
                .andExpect(jsonPath("$.error.details.operationId").value(operationId));
        assertThat(fake.sentHex()).hasSize(sentBefore);

        // A new session on the same (now ACTIVE) card; a new key for the student is refused while UNKNOWN.
        String second = openSession(active(UID));
        issue("key-unknown-002", student.getId(), second, PIN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STUDENT_ALREADY_HAS_CARD"));

        fake.respond(active(UID));
        reconcile(operationId, second)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.operationStatus").value("RECONCILED"))
                .andExpect(jsonPath("$.data.issuanceStatus").value("ISSUED"))
                .andExpect(jsonPath("$.data.puk").doesNotExist());
        assertThat(fake.sentHex().stream().filter(hex -> hex.startsWith("80010000")).count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT issuance_status FROM cards WHERE card_uid = ?", String.class, UID))
                .isEqualTo("ISSUED");

        // Reconciling again is idempotent: no APDU.
        int sentAfter = fake.sentHex().size();
        reconcile(operationId, second).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationStatus").value("RECONCILED"));
        assertThat(fake.sentHex()).hasSize(sentAfter);
    }

    @Test
    void unknownIssue_onABlankCard_staysUnknown_keepsTheSlot_andIsNeverResent_evenWithAClientConfirmation() throws Exception {
        ((FixedCardIdGenerator) cardIds).willReturn(UID);
        String sessionId = openSession(BLANK);
        fake.respond(BLANK).respond(BLANK)
                .failTransmit(new CardTransportException(Reason.IO_ERROR, Delivery.POSSIBLY_DELIVERED, "reset", null));
        long operationId = json(issue("key-blankrec-01", student.getId(), sessionId, PIN)
                .andExpect(status().isBadGateway()))
                .path("error").path("details").path("operationId").asLong();

        // M2-D10: a BLANK card cannot prove it is the card that received ISSUE_CARD. A client "confirmation" flag
        // (from the old draft) is ignored: the operation stays UNKNOWN, the student keeps the slot, nothing is resent.
        String second = openSession(BLANK);
        fake.respond(BLANK);
        reconcileRaw(operationId, "{\"sessionId\":\"" + second + "\",\"sameCardConfirmed\":true}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_MISMATCH"))
                .andExpect(jsonPath("$.error.details.operationId").value(operationId))
                .andExpect(jsonPath("$.error.details.observedState").value("BLANK"));
        fake.respond(active("0102030405060708"));
        reconcile(operationId, second)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_MISMATCH"))
                .andExpect(jsonPath("$.error.details.observedState").value("ACTIVE"));

        assertThat(jdbc.queryForObject("SELECT status FROM card_operations WHERE id = ?", String.class, operationId))
                .isEqualTo("UNKNOWN");
        Map<String, Object> card = jdbc.queryForMap("SELECT * FROM cards WHERE card_uid = ?", UID);
        assertThat(card).containsEntry("issuance_status", "UNKNOWN");
        assertThat(((Number) card.get("current_student_id")).longValue()).isEqualTo(student.getId());
        assertThat(fake.sentHex().stream().filter(hex -> hex.startsWith("80010000")).count()).isEqualTo(1);
        issue("key-blankrec-02", student.getId(), second, PIN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STUDENT_ALREADY_HAS_CARD"));
    }

    @Test
    void transportFailureBeforeDelivery_isFailedNotSent() throws Exception {
        ((FixedCardIdGenerator) cardIds).willReturn(UID);
        String sessionId = openSession(BLANK);
        fake.respond(BLANK).respond(BLANK)
                .failTransmit(CardTransportException.notSent(Reason.IO_ERROR, "card removed"));

        long operationId = json(issue("key-notsent-001", student.getId(), sessionId, PIN)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_COMMUNICATION_FAILED")))
                .path("error").path("details").path("operationId").asLong();

        Map<String, Object> op = jdbc.queryForMap("SELECT * FROM card_operations WHERE id = ?", operationId);
        assertThat(op).containsEntry("status", "FAILED").containsEntry("sw_hex", null);
        assertThat((String) op.get("failure_reason")).startsWith("NOT_SENT");
        assertThat(jdbc.queryForObject("SELECT issuance_status FROM cards WHERE card_uid = ?", String.class, UID))
                .isEqualTo("FAILED");
    }

    @Test
    void abandonedOperations_areSettledOnReplay_preparedAsNotSent_inFlightAsUnknown() throws Exception {
        String sessionId = openSession(BLANK);
        Student second = data.student("CI0003", "Second");
        long preparedCard = data.card(student.getId(), "C1C2C3C4C5C6C7C8", "PENDING", "ACTIVE");
        long inFlightCard = data.card(second.getId(), "D1D2D3D4D5D6D7D8", "PENDING", "ACTIVE");
        jdbc.update("UPDATE cards SET expires_on = ? WHERE id IN (?, ?)", EXPIRES, preparedCard, inFlightCard);
        data.operation(preparedCard, admin.getId(), "key-crash-prep-1", "ISSUE_CARD", "PREPARED");
        data.operation(inFlightCard, admin.getId(), "key-crash-flight", "ISSUE_CARD", "IN_FLIGHT");

        issue("key-crash-prep-1", student.getId(), sessionId, PIN)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_OPERATION_FAILED"))
                .andExpect(jsonPath("$.error.details.failureReason").value(startsWith("NOT_SENT")));
        issue("key-crash-flight", second.getId(), sessionId, PIN)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_OPERATION_UNKNOWN"));

        assertThat(jdbc.queryForObject("SELECT issuance_status FROM cards WHERE id = ?", String.class, preparedCard))
                .isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT issuance_status FROM cards WHERE id = ?", String.class, inFlightCard))
                .isEqualTo("UNKNOWN");
        assertThat(fake.sentHex()).hasSize(2);   // only the session open
    }

    @Test
    void profileBytes_areNfcUtf8_dobIsBcd_andExpiryIsBcd() throws Exception {
        ((FixedCardIdGenerator) cardIds).willReturn(UID);
        String nfdName = Normalizer.normalize("Đặng Thị Thuỷ Tiên", Normalizer.Form.NFD);
        Student vn = studentRepository.saveAndFlush(Student.create("CI0099", nfdName, LocalDate.of(2004, 12, 3),
                "CNTT K65", null));
        String sessionId = openSession(BLANK);
        fake.respond(BLANK).respond(BLANK).respond("9000").respond(active(UID));

        issue("key-profile-001", vn.getId(), sessionId, PIN).andExpect(status().isCreated());

        byte[] payload = Arrays.copyOfRange(HexFormat.of().parseHex(lastIssueApdu()), 5, 5 + 131);
        byte[] profile = Arrays.copyOfRange(payload, 31, 131);
        assertThat(new String(profile, 0, 6, StandardCharsets.US_ASCII)).isEqualTo("CI0099");
        assertThat(text(profile, 12, 48)).isEqualTo(Normalizer.normalize(nfdName, Normalizer.Form.NFC));
        assertThat(HexFormat.of().formatHex(profile, 60, 64)).isEqualTo("20041203");
        assertThat(text(profile, 64, 32)).isEqualTo("CNTT K65");
        assertThat(HexFormat.of().formatHex(profile, 96, 100))
                .isEqualTo(String.format("%04d%02d%02d", EXPIRES.getYear(), EXPIRES.getMonthValue(), EXPIRES.getDayOfMonth()));
    }

    @Test
    void tooLongTextOrMissingDob_is422_withFieldErrors_beforeAnyJournalRowOrWrite() throws Exception {
        String longName = "Nguyễn Thị Phương Thảo Hoàng Ngọc Diễm Quỳnh Trang";        // > 48 UTF-8 bytes (NFC)
        Student tooLong = studentRepository.saveAndFlush(Student.create("CI0097", longName, LocalDate.of(2004, 1, 1),
                "Khoa Công nghệ Thông tin và Truyền thông", null));            // > 32 bytes
        Student noDob = studentRepository.saveAndFlush(Student.create("CI0098", "Lê An", null, null, null));
        String sessionId = openSession(BLANK);

        issue("key-toolong-001", tooLong.getId(), sessionId, PIN)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PROFILE_NOT_ENCODABLE"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("fullName"))
                .andExpect(jsonPath("$.error.fieldErrors[1].field").value("classDepartment"));
        issue("key-nodob-0001", noDob.getId(), sessionId, PIN)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PROFILE_NOT_ENCODABLE"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("dateOfBirth"));

        assertThat(fake.sentHex()).hasSize(2);   // only the session open
        assertThat(count("SELECT COUNT(*) FROM card_operations")).isZero();
        assertThat(count("SELECT COUNT(*) FROM cards WHERE student_id IN (" + tooLong.getId() + "," + noDob.getId() + ")"))
                .isZero();
    }

    @Test
    void invalidRequests_areRejectedBeforeAnyApdu_andNeverEchoThePin() throws Exception {
        String sessionId = openSession(BLANK);
        String response = issue("key-invalid-01", student.getId(), sessionId, "12a4")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("pin"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("12a4");
        issue("key-invalid-02", student.getId(), sessionId, "123")
                .andExpect(status().isBadRequest());
        for (String badPuk : new String[] {"1234567", "123456789", "12a45678"}) {
            String body = mvc.perform(post("/api/v1/cards/issue").with(httpBasic(ADMIN, TestData.PASSWORD))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(issueJson("key-invalid-p1", student.getId(), sessionId, PIN, badPuk, EXPIRES)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors[0].field").value("puk"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain(badPuk).doesNotContain(PIN);
        }
        mvc.perform(post("/api/v1/cards/issue").with(httpBasic(ADMIN, TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(issueJson("key-invalid-p2", student.getId(), sessionId, PIN, null, EXPIRES)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("puk"));
        // M2-D7: "today" in Asia/Ho_Chi_Minh is not a valid expiry; more than 10 years ahead neither.
        LocalDate todayIct = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        for (LocalDate bad : new LocalDate[] {todayIct, todayIct.plusYears(10).plusDays(1)}) {
            mvc.perform(post("/api/v1/cards/issue").with(httpBasic(ADMIN, TestData.PASSWORD))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(issueJson("key-invalid-e1", student.getId(), sessionId, PIN, bad)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.error.fieldErrors[0].field").value("expiresOn"));
        }
        mvc.perform(post("/api/v1/cards/issue").with(httpBasic(ADMIN, TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(issueJson("key-invalid-03", student.getId(), sessionId, PIN, LocalDate.now().minusDays(1))))
                .andExpect(status().isBadRequest());
        issue("short", student.getId(), sessionId, PIN).andExpect(status().isBadRequest());
        issue("key-invalid-05", 999_999L, sessionId, PIN)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STUDENT_NOT_FOUND"));

        assertThat(fake.sentHex()).hasSize(2);   // only the session open
        assertThat(count("SELECT COUNT(*) FROM card_operations")).isZero();
    }

    @Test
    void studentRole_isForbidden_andAnotherAdminsSession_looksMissing() throws Exception {
        data.studentWithAccount("CI0005", "ci-student");
        data.admin("ci-admin-c");
        String sessionId = openSession(BLANK);

        mvc.perform(post("/api/v1/cards/issue").with(httpBasic("ci-student", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(issueJson("key-role-00001", student.getId(), sessionId, PIN, EXPIRES)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/cards/issue").with(httpBasic("ci-admin-c", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(issueJson("key-role-00002", student.getId(), sessionId, PIN, EXPIRES)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_SESSION_NOT_FOUND"));
        mvc.perform(post("/api/v1/cards/operations/1/reconcile").with(httpBasic("ci-student", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"sessionId\":\"x\"}"))
                .andExpect(status().isForbidden());
        assertThat(fake.sentHex()).hasSize(2);
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private String openSession(String statusResponse) throws Exception {
        fake.respond("9000").respond(statusResponse);
        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body).path("data").path("sessionId").asString();
    }

    private ResultActions issue(String key, long studentId, String sessionId, String pin) throws Exception {
        return mvc.perform(post("/api/v1/cards/issue").with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(issueJson(key, studentId, sessionId, pin, EXPIRES)));
    }

    private ResultActions reconcile(long operationId, String sessionId) throws Exception {
        return reconcileRaw(operationId, "{\"sessionId\":\"" + sessionId + "\"}");
    }

    private ResultActions reconcileRaw(long operationId, String body) throws Exception {
        return mvc.perform(post("/api/v1/cards/operations/{id}/reconcile", operationId)
                .with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String issueJson(String key, long studentId, String sessionId, String pin, LocalDate expiresOn) {
        return issueJson(key, studentId, sessionId, pin, PUK, expiresOn);
    }

    private static String issueJson(String key, long studentId, String sessionId, String pin, String puk,
                                    LocalDate expiresOn) {
        return "{\"idempotencyKey\":\"" + key + "\",\"sessionId\":\"" + sessionId + "\",\"studentId\":" + studentId
                + ",\"pin\":\"" + pin + "\"" + (puk == null ? "" : ",\"puk\":\"" + puk + "\"")
                + ",\"expiresOn\":\"" + expiresOn + "\"}";
    }

    private static JsonNode json(ResultActions result) throws Exception {
        return JSON.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private String lastIssueApdu() {
        return fake.sentHex().stream().filter(hex -> hex.startsWith("80010000")).reduce((a, b) -> b).orElseThrow();
    }

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    private static String active(String uid) {
        return "01 03 05 " + uid + " 9000";
    }

    private static String text(byte[] source, int offset, int width) {
        int end = offset;
        while (end < offset + width && source[end] != 0) {
            end++;
        }
        return new String(source, offset, end - offset, StandardCharsets.UTF_8);
    }
}
