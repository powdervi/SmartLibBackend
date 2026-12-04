package org.example.smartlibrary.integration;

import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.ProfileCodec;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Delivery;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.support.FakeApduTransport;
import org.example.smartlibrary.support.IntegrationTest;
import org.example.smartlibrary.support.TestData;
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
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M3 REST → CardGateway with a FAKE transport (NOT the simulator): UNBLOCK (2C), SET_INFO (31), SET_PHOTO (33),
 * GET_PHOTO (32). Checks APDU order/encoding inside one exclusive unit, MySQL card check, journal states, status-word
 * mapping, UNKNOWN without retry, read-back verification, and that no PIN/PUK leaks. Not an end-to-end proof.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@Import(CardM3WriteIntegrationTest.FakeTransportConfig.class)
class CardM3WriteIntegrationTest {

    private static final String ADMIN = "m3-admin";
    private static final String PIN = "482915";
    private static final String PUK = "87654321";
    private static final String NEW_PIN = "5678";
    private static final String UID = "F102030405060708";
    private static final String ACTIVE_3 = "01 03 05 " + UID + " 9000";
    private static final String BLOCKED = "02 00 05 " + UID + " 9000";
    private static final String GET_STATUS = "800400000B";
    private static final String GET_INFO = "8030000064";
    private static final String UNBLOCK = "802C00000D" + ascii(PUK) + "04" + ascii(NEW_PIN);
    private static final CardProfile CHIP = new CardProfile("M2DEMO02", "Sinh Viên Demo", LocalDate.of(2004, 5, 25),
            "Demo M2 CNTT", LocalDate.of(2030, 12, 4));

    @TestConfiguration
    static class FakeTransportConfig {
        @Bean
        @Primary
        FakeApduTransport fakeApduTransport() {
            return new FakeApduTransport();
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TestData data;
    @Autowired
    private ApduTransport transport;
    @Autowired
    private CardSessionManager sessions;
    @Autowired
    private JdbcTemplate jdbc;

    private FakeApduTransport fake;
    private Student student;
    private long cardId;

    @BeforeEach
    void setUp() {
        sessions.closeAll();
        fake = (FakeApduTransport) transport;
        fake.reset();
        data.admin(ADMIN);
        student = data.student("M2DEMO02", "Sinh Viên Demo");
        cardId = data.card(student.getId(), UID, "ISSUED", "ACTIVE");
    }

    // ===== UNBLOCK ==================================================================================================

    @Test
    void unblock_onBlockedCard_sendsOneUnblock_journalsSucceeded_andRequiresANewVerify(CapturedOutput output)
            throws Exception {
        String sessionId = openSession(BLOCKED);
        fake.respond(BLOCKED).respond("9000").respond(ACTIVE_3);

        String body = unblock(sessionId, PUK, NEW_PIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unblocked").value(true))
                .andExpect(jsonPath("$.data.cardUid").value(UID))
                .andExpect(jsonPath("$.data.cardId").value(cardId))
                .andExpect(jsonPath("$.data.appletState").value("ACTIVE"))
                .andExpect(jsonPath("$.data.pinTriesLeft").value(3))
                .andExpect(jsonPath("$.data.pukTriesLeft").value(5))
                .andExpect(jsonPath("$.data.pinVerified").value(false))
                .andReturn().getResponse().getContentAsString();

        assertThat(fake.sentHex()).endsWith(GET_STATUS, UNBLOCK, GET_STATUS);
        assertThat(fake.exclusiveLog()).endsWith("BEGIN", "APDU", "APDU", "APDU", "END");
        assertThat(lastOperation()).containsEntry("operation_type", "UNBLOCK").containsEntry("status", "SUCCEEDED")
                .containsEntry("sw_hex", "9000");
        assertThat(body).doesNotContain(PUK).doesNotContain(NEW_PIN);
        assertThat(output.getAll()).doesNotContain(PUK).doesNotContain(ascii(PUK)).doesNotContain(ascii(NEW_PIN));
        assertThat(jdbc.queryForList("SELECT failure_reason FROM card_operations", String.class).toString())
                .doesNotContain(PUK).doesNotContain(NEW_PIN);

        fake.respond(ACTIVE_3);
        profile(sessionId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
    }

    @Test
    void unblock_wrongPuk_isFailedWithTriesLeft_lastPukDestroys_destroyedCardNotTried() throws Exception {
        String sessionId = openSession(BLOCKED);
        fake.respond(BLOCKED).respond("63C4");
        unblock(sessionId, PUK, NEW_PIN).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PUK_INCORRECT"))
                .andExpect(jsonPath("$.error.details.pukTriesLeft").value(4))
                .andExpect(jsonPath("$.error.details.operationId").exists());
        assertThat(lastOperation()).containsEntry("status", "FAILED").containsEntry("sw_hex", "63C4");

        fake.respond("02 00 01 " + UID + " 9000").respond("6983");
        unblock(sessionId, PUK, NEW_PIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_DESTROYED"));

        int sent = fake.sentHex().size();
        fake.respond("03 00 00 " + UID + " 9000");
        unblock(sessionId, PUK, NEW_PIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_DESTROYED"));
        assertThat(fake.sentHex()).hasSize(sent + 1);   // GET_STATUS only
        assertThat(fake.sentHex()).filteredOn(UNBLOCK::equals).hasSize(2);   // one per request, never retried
    }

    @Test
    void unblock_lostResponse_isUnknown_sessionClosed_noRetry() throws Exception {
        String sessionId = openSession(BLOCKED);
        fake.respond(BLOCKED).failTransmit(new CardTransportException(Reason.TIMEOUT, Delivery.POSSIBLY_DELIVERED,
                "no answer", null));
        unblock(sessionId, PUK, NEW_PIN).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_WRITE_UNKNOWN"))
                .andExpect(jsonPath("$.error.details.operation").value("UNBLOCK"))
                .andExpect(jsonPath("$.error.details.outcome").value("UNKNOWN"));
        assertThat(fake.sentHex()).endsWith(GET_STATUS, UNBLOCK);
        assertThat(fake.allSessionsClosed()).isTrue();
        assertThat(lastOperation()).containsEntry("status", "UNKNOWN");
    }

    @Test
    void unblock_validation_unregisteredCard_andStudent_sendNoUnblock() throws Exception {
        String sessionId = openSession(BLOCKED);
        int sent = fake.sentHex().size();
        unblock(sessionId, "1234567", NEW_PIN).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("puk"));
        unblock(sessionId, PUK, "12").andExpect(status().isBadRequest());
        assertThat(fake.sentHex()).hasSize(sent);

        data.studentWithAccount("M3S0001", "m3-student");
        mvc.perform(post("/api/v1/card-sessions/{id}/unblock", sessionId).with(httpBasic("m3-student", TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(unblockJson(PUK, NEW_PIN)))
                .andExpect(status().isForbidden());

        jdbc.update("DELETE FROM cards WHERE id = ?", cardId);
        fake.respond(BLOCKED);
        unblock(sessionId, PUK, NEW_PIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_REGISTERED"));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("802C"));
    }

    // ===== SET_INFO =================================================================================================

    @Test
    void setInfo_merges_writes84Bytes_verifiesReadBack_andSyncsMySql() throws Exception {
        String sessionId = verifiedSession();
        CardProfile written = new CardProfile("M2DEMO02", "Nguyễn Văn Mới", CHIP.birthDate(), "CNTT-K66",
                CHIP.expiryDate());
        fake.respond(ACTIVE_3).respond(profileResponse(CHIP)).respond("9000").respond(profileResponse(written));

        updateProfile(sessionId, Map.of("fullName", "Nguyễn Văn Mới", "classDepartment", "CNTT-K66"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updated").value(true))
                .andExpect(jsonPath("$.data.verified").value(true))
                .andExpect(jsonPath("$.data.mysqlSynced").value(true))
                .andExpect(jsonPath("$.data.profile.studentCode").value("M2DEMO02"))
                .andExpect(jsonPath("$.data.profile.fullName").value("Nguyễn Văn Mới"))
                .andExpect(jsonPath("$.data.profile.birthDate").value("2004-05-25"))
                .andExpect(jsonPath("$.data.profile.classDepartment").value("CNTT-K66"))
                .andExpect(jsonPath("$.data.profile.expiryDate").value("2030-12-04"))
                .andExpect(jsonPath("$.data.profile.source").value("CHIP"));

        String setInfo = "8031000054" + HexFormat.of().withUpperCase().formatHex(
                Arrays.copyOfRange(ProfileCodec.encode(written), 12, 96));
        assertThat(fake.sentHex()).endsWith(GET_STATUS, GET_INFO, setInfo, GET_INFO);
        assertThat(fake.exclusiveLog()).endsWith("BEGIN", "APDU", "APDU", "APDU", "APDU", "END");
        assertThat(lastOperation()).containsEntry("operation_type", "SET_INFO").containsEntry("status", "SUCCEEDED");
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT student_code, full_name, class_department, date_of_birth FROM students WHERE id = ?", student.getId());
        assertThat(row).containsEntry("student_code", "M2DEMO02").containsEntry("full_name", "Nguyễn Văn Mới")
                .containsEntry("class_department", "CNTT-K66");
    }

    @Test
    void setInfo_requiresVerifiedPin_validatesBytes_beforeAnyWrite() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3);
        updateProfile(sessionId, Map.of("fullName", "Ok")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
        int sent = fake.sentHex().size();

        updateProfile(sessionId, Map.of("fullName", "Ư".repeat(25))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PROFILE_NOT_ENCODABLE"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("fullName"));
        updateProfile(sessionId, Map.of("classDepartment", "x".repeat(33))).andExpect(status().isUnprocessableContent());
        updateProfile(sessionId, Map.of("dateOfBirth", "2999-01-01")).andExpect(status().isUnprocessableContent());
        updateProfile(sessionId, Map.of("fullName", "  ")).andExpect(status().isUnprocessableContent());
        updateProfile(sessionId, Map.of()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        assertThat(fake.sentHex()).hasSize(sent);
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("8031"));
    }

    @Test
    void setInfo_cardRefuses6982_isFailed_flagCleared_mysqlUntouched() throws Exception {
        String sessionId = verifiedSession();
        fake.respond(ACTIVE_3).respond(profileResponse(CHIP)).respond("6982");
        updateProfile(sessionId, Map.of("fullName", "Khác")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"))
                .andExpect(jsonPath("$.error.details.operationId").exists());
        assertThat(lastOperation()).containsEntry("status", "FAILED").containsEntry("sw_hex", "6982");
        assertThat(fullNameInMySql()).isEqualTo("Sinh Viên Demo");

        fake.respond(ACTIVE_3);
        int sent = fake.sentHex().size();
        updateProfile(sessionId, Map.of("fullName", "Khác")).andExpect(status().isConflict());
        assertThat(fake.sentHex()).hasSize(sent + 1);
    }

    @Test
    void setInfo_lostResponse_isUnknown_mysqlUntouched_noRetry() throws Exception {
        String sessionId = verifiedSession();
        fake.respond(ACTIVE_3).respond(profileResponse(CHIP))
                .failTransmit(new CardTransportException(Reason.IO_ERROR, Delivery.POSSIBLY_DELIVERED, "gone", null));
        updateProfile(sessionId, Map.of("fullName", "Khác")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_WRITE_UNKNOWN"))
                .andExpect(jsonPath("$.error.details.operation").value("SET_INFO"));
        assertThat(fake.sentHex()).filteredOn(hex -> hex.startsWith("8031")).hasSize(1);
        assertThat(fake.sentHex().get(fake.sentHex().size() - 1)).startsWith("8031");
        assertThat(lastOperation()).containsEntry("status", "UNKNOWN");
        assertThat(fullNameInMySql()).isEqualTo("Sinh Viên Demo");
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void setInfo_readBackDiffers_isVerifyFailed_unknown_mysqlUntouched() throws Exception {
        String sessionId = verifiedSession();
        fake.respond(ACTIVE_3).respond(profileResponse(CHIP)).respond("9000").respond(profileResponse(CHIP));
        updateProfile(sessionId, Map.of("fullName", "Khác")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_WRITE_VERIFY_FAILED"));
        assertThat(lastOperation()).containsEntry("status", "UNKNOWN");
        assertThat(fullNameInMySql()).isEqualTo("Sinh Viên Demo");
    }

    // ===== SET_PHOTO ================================================================================================

    @Test
    void setPhoto_3072Bytes_is13BlocksInOrder_thenReadBackVerified() throws Exception {
        String sessionId = verifiedSession();
        byte[] jpeg = jpeg(3072);
        List<byte[]> blocks = blocks(jpeg);
        assertThat(blocks).hasSize(13);
        assertThat(blocks.get(12)).hasSize(194);

        fake.respond(ACTIVE_3);
        blocks.forEach(b -> fake.respond("9000"));
        blocks.forEach(b -> fake.respond(hex(b) + "9000"));
        uploadPhoto(sessionId, jpeg).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stored").value(true))
                .andExpect(jsonPath("$.data.sizeBytes").value(3072))
                .andExpect(jsonPath("$.data.blocks").value(13))
                .andExpect(jsonPath("$.data.verified").value(true))
                .andExpect(jsonPath("$.data.sha256").value(sha256(jpeg)));

        List<String> writes = fake.sentHex().stream().filter(h -> h.startsWith("8033")).toList();
        assertThat(writes).hasSize(13);
        for (int i = 0; i < 13; i++) {
            String lc = String.format("%02X", blocks.get(i).length);
            assertThat(writes.get(i)).isEqualTo("8033" + String.format("%04X", i) + lc + hex(blocks.get(i)));
        }
        List<String> reads = fake.sentHex().stream().filter(h -> h.startsWith("8032")).toList();
        assertThat(reads).hasSize(13).first().isEqualTo("8032000" + "0F0");
        assertThat(fake.exclusiveLog().stream().filter("BEGIN"::equals).count()).isEqualTo(3);   // open, verify, upload
        assertThat(lastOperation()).containsEntry("operation_type", "SET_PHOTO").containsEntry("status", "SUCCEEDED");
    }

    @Test
    void setPhoto_rejected_invalid_or_withoutPin_sendsNoBlock() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3);
        uploadPhoto(sessionId, jpeg(100)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
        int sent = fake.sentHex().size();
        uploadPhoto(sessionId, jpeg(3073)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PHOTO_INVALID"))
                .andExpect(jsonPath("$.error.details.maxBytes").value(3072));
        uploadPhoto(sessionId, "not a jpeg".getBytes(StandardCharsets.US_ASCII)).andExpect(status().isUnprocessableContent());
        uploadPhoto(sessionId, new byte[0]).andExpect(status().isBadRequest())   // empty body: rejected while reading it
                .andExpect(jsonPath("$.error.code").value("MALFORMED_REQUEST"));
        mvc.perform(put("/api/v1/card-sessions/{id}/photo", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"));
        assertThat(fake.sentHex()).hasSize(sent);
    }

    @Test
    void setPhoto_blockRejectedMidway_isFailed_noFurtherBlocks_chipPhotoNone() throws Exception {
        String sessionId = verifiedSession();
        fake.respond(ACTIVE_3).respond("9000").respond("9000").respond("9000").respond("6985");
        uploadPhoto(sessionId, jpeg(2000)).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_COMMAND_REJECTED"))
                .andExpect(jsonPath("$.error.details.sw").value("6985"))
                .andExpect(jsonPath("$.error.details.block").value(3))
                .andExpect(jsonPath("$.error.details.totalBlocks").value(9))
                .andExpect(jsonPath("$.error.details.chipPhoto").value("NONE"));
        assertThat(fake.sentHex()).filteredOn(h -> h.startsWith("8033")).hasSize(4);
        assertThat(lastOperation()).containsEntry("status", "FAILED").containsEntry("sw_hex", "6985");
    }

    @Test
    void setPhoto_lostMidway_isUnknown_withProgress_noRetry() throws Exception {
        String sessionId = verifiedSession();
        fake.respond(ACTIVE_3).respond("9000").respond("9000")
                .failTransmit(new CardTransportException(Reason.TIMEOUT, Delivery.POSSIBLY_DELIVERED, "x", null));
        uploadPhoto(sessionId, jpeg(1000)).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_WRITE_UNKNOWN"))
                .andExpect(jsonPath("$.error.details.blocksAcknowledged").value(2))
                .andExpect(jsonPath("$.error.details.totalBlocks").value(5));
        assertThat(fake.sentHex()).filteredOn(h -> h.startsWith("8033")).hasSize(3);
        assertThat(fake.sentHex().get(fake.sentHex().size() - 1)).startsWith("80330002");
        assertThat(lastOperation()).containsEntry("status", "UNKNOWN");
    }

    // ===== GET_PHOTO ================================================================================================

    @Test
    void getPhoto_readsAndJoinsBlocks_returnsJpeg() throws Exception {
        String sessionId = verifiedSession();
        byte[] jpeg = jpeg(241);
        List<byte[]> blocks = blocks(jpeg);
        fake.respond(ACTIVE_3);
        blocks.forEach(b -> fake.respond(hex(b) + "9000"));
        mvc.perform(get("/api/v1/card-sessions/{id}/photo", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(header().string("X-Photo-Sha256", sha256(jpeg)))
                .andExpect(header().string("X-Card-Uid", UID))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(jpeg));
        assertThat(fake.sentHex()).endsWith(GET_STATUS, "80320000F0", "80320001F0");
    }

    @Test
    void getPhoto_none_malformed_orWithoutPin() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3);
        photo(sessionId).andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
        assertThat(fake.sentHex()).noneMatch(h -> h.startsWith("8032"));

        verify(sessionId);
        fake.respond(ACTIVE_3).respond("6A88");
        photo(sessionId).andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("CARD_PHOTO_NOT_FOUND"));
        fake.respond(ACTIVE_3).respond("6A88");   // Android sends Accept: image/jpeg, application/json
        mvc.perform(get("/api/v1/card-sessions/{id}/photo", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                        .accept(MediaType.IMAGE_JPEG, MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("CARD_PHOTO_NOT_FOUND"));
        fake.respond(ACTIVE_3).respond("1388" + "00".repeat(238) + "9000");   // claims 5000 bytes
        photo(sessionId).andExpect(status().isBadGateway()).andExpect(jsonPath("$.error.code").value("CARD_RESPONSE_INVALID"));
        fake.respond(ACTIVE_3).respond("00F1" + "00".repeat(238) + "9000").respond("0000" + "9000");   // block 1 has the wrong size
        photo(sessionId).andExpect(status().isBadGateway()).andExpect(jsonPath("$.error.code").value("CARD_RESPONSE_INVALID"));
    }

    // ===== helpers ==================================================================================================

    private String openSession(String status) throws Exception {
        fake.respond("9000").respond(status);
        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(body).path("data").path("sessionId").asString();
    }

    private String verifiedSession() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        verify(sessionId);
        return sessionId;
    }

    private void verify(String sessionId) throws Exception {
        fake.respond(ACTIVE_3).respond("9000").respond(ACTIVE_3);
        mvc.perform(post("/api/v1/card-sessions/{id}/verify-pin", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"" + PIN + "\"}")).andExpect(status().isOk());
    }

    private ResultActions unblock(String sessionId, String puk, String newPin) throws Exception {
        return mvc.perform(post("/api/v1/card-sessions/{id}/unblock", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(unblockJson(puk, newPin)));
    }

    private ResultActions updateProfile(String sessionId, Map<String, String> fields) throws Exception {
        return mvc.perform(patch("/api/v1/card-sessions/{id}/profile", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(JsonMapper.builder().build().writeValueAsString(fields)));
    }

    private ResultActions uploadPhoto(String sessionId, byte[] jpeg) throws Exception {
        return mvc.perform(put("/api/v1/card-sessions/{id}/photo", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.IMAGE_JPEG).content(jpeg));
    }

    private ResultActions profile(String sessionId) throws Exception {
        return mvc.perform(get("/api/v1/card-sessions/{id}/profile", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)));
    }

    private ResultActions photo(String sessionId) throws Exception {
        return mvc.perform(get("/api/v1/card-sessions/{id}/photo", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)));
    }

    private Map<String, Object> lastOperation() {
        return jdbc.queryForMap("SELECT operation_type, status, sw_hex, failure_reason FROM card_operations "
                + "WHERE card_id = ? ORDER BY id DESC LIMIT 1", cardId);
    }

    private String fullNameInMySql() {
        return jdbc.queryForObject("SELECT full_name FROM students WHERE id = ?", String.class, student.getId());
    }

    private static String unblockJson(String puk, String newPin) {
        return "{\"puk\":\"" + puk + "\",\"newPin\":\"" + newPin + "\"}";
    }

    private static String profileResponse(CardProfile profile) {
        return HexFormat.of().formatHex(ProfileCodec.encode(profile)) + "9000";
    }

    /** A byte array that passes the JPEG marker check: FFD8FF ... FFD9. */
    private static byte[] jpeg(int size) {
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) {
            bytes[i] = (byte) (i * 7 + 3);
        }
        if (size >= 4) {
            bytes[0] = (byte) 0xFF;
            bytes[1] = (byte) 0xD8;
            bytes[2] = (byte) 0xFF;
            bytes[size - 2] = (byte) 0xFF;
            bytes[size - 1] = (byte) 0xD9;
        }
        return bytes;
    }

    private static List<byte[]> blocks(byte[] jpeg) {
        byte[] payload = new byte[jpeg.length + 2];
        payload[0] = (byte) (jpeg.length >> 8);
        payload[1] = (byte) jpeg.length;
        System.arraycopy(jpeg, 0, payload, 2, jpeg.length);
        List<byte[]> out = new java.util.ArrayList<>();
        for (int from = 0; from < payload.length; from += 240) {
            out.add(Arrays.copyOfRange(payload, from, Math.min(payload.length, from + 240)));
        }
        return out;
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String ascii(String digits) {
        return HexFormat.of().withUpperCase().formatHex(digits.getBytes(StandardCharsets.US_ASCII));
    }
}
