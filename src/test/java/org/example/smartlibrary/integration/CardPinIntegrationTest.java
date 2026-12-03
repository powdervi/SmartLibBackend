package org.example.smartlibrary.integration;

import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.ProfileCodec;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * VERIFY_PIN → GET_INFO over REST on ONE card session, with a FAKE transport (NOT the simulator): no re-SELECT, no
 * protected read before PIN, card answers (63Cx, 6983, 6982) mapped to stable error codes.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@Import(CardPinIntegrationTest.FakeTransportConfig.class)
class CardPinIntegrationTest {

    private static final String ADMIN = "pin-admin";
    private static final String PIN = "482915";
    private static final String UID = "F102030405060708";
    private static final String ACTIVE_3 = "01 03 05 " + UID + " 9000";
    private static final String SELECT = "00A4040006F04C49420001";
    private static final String GET_STATUS = "800400000B";
    private static final String GET_INFO = "8030000064";
    private static final CardProfile PROFILE = new CardProfile("PCSC-TEST-01", "Sinh viên thử", null, "PCSC QA",
            LocalDate.of(2030, 12, 31));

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

    private FakeApduTransport fake;

    @BeforeEach
    void setUp() {
        sessions.closeAll();
        fake = (FakeApduTransport) transport;
        fake.reset();
        data.admin(ADMIN);
    }

    @Test
    void verifyThenProfile_onTheSameSession_withoutReselect_andPinNeverEchoedOrLogged(CapturedOutput output)
            throws Exception {
        String sessionId = openSession(ACTIVE_3);

        // Before PIN: refused by the backend, nothing protected is even requested from the card.
        fake.respond(ACTIVE_3);
        profile(sessionId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
        assertThat(fake.sentHex()).doesNotContain(GET_INFO);

        fake.respond(ACTIVE_3).respond("9000").respond(ACTIVE_3);
        String body = verify(sessionId, PIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.verified").value(true))
                .andExpect(jsonPath("$.data.cardUid").value(UID))
                .andExpect(jsonPath("$.data.pinTriesLeft").value(3))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(PIN);

        // A later request (the user waited): GET_STATUS + GET_INFO only, still no SELECT.
        fake.respond(ACTIVE_3).respond(profileResponse());
        profile(sessionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cardUid").value(UID))
                .andExpect(jsonPath("$.data.studentCode").value("PCSC-TEST-01"))
                .andExpect(jsonPath("$.data.fullName").value("Sinh viên thử"))
                .andExpect(jsonPath("$.data.birthDate").doesNotExist())
                .andExpect(jsonPath("$.data.classDepartment").value("PCSC QA"))
                .andExpect(jsonPath("$.data.expiryDate").value("2030-12-31"))
                .andExpect(jsonPath("$.data.source").value("CHIP"))
                .andExpect(jsonPath("$.data.readAt").exists());

        assertThat(fake.sentHex()).filteredOn(SELECT::equals).hasSize(1);
        assertThat(fake.sentHex()).containsSubsequence(GET_STATUS, "8020000006" + ascii(PIN), GET_STATUS, GET_STATUS, GET_INFO);
        assertThat(fake.exclusiveLog()).endsWith("BEGIN", "APDU", "APDU", "APDU", "END", "BEGIN", "APDU", "APDU", "END");
        assertThat(output.getAll()).doesNotContain(PIN).doesNotContain(ascii(PIN));
    }

    @Test
    void wrongPin_returnsTriesLeft_andLeavesTheSessionUnverified() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3).respond("63C2");

        verify(sessionId, "0000")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_INCORRECT"))
                .andExpect(jsonPath("$.error.details.pinTriesLeft").value(2));

        int sent = fake.sentHex().size();
        fake.respond("01 02 05 " + UID + " 9000");
        profile(sessionId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
        assertThat(fake.sentHex()).hasSize(sent + 1).doesNotContain(GET_INFO);
    }

    @Test
    void thirdWrongPin_blocks_andABlockedCardIsNotEvenTried() throws Exception {
        String sessionId = openSession("01 01 05 " + UID + " 9000");
        fake.respond("01 01 05 " + UID + " 9000").respond("6983");
        verify(sessionId, "0000")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_BLOCKED"))
                .andExpect(jsonPath("$.error.details.pinTriesLeft").value(0));

        fake.respond("02 00 05 " + UID + " 9000");
        int sent = fake.sentHex().size();
        verify(sessionId, PIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_BLOCKED"));
        assertThat(fake.sentHex()).hasSize(sent + 1);   // GET_STATUS only, no VERIFY_PIN
    }

    @Test
    void blankOrDestroyedCard_isRefusedWithoutVerify() throws Exception {
        String sessionId = openSession("00 03 05 0000000000000000 9000");
        fake.respond("00 03 05 0000000000000000 9000");
        verify(sessionId, PIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_ISSUED"));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80200000"));
    }

    @Test
    void cardLostItsPinSession_6982_isReportedAndTheBackendFlagCleared() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3).respond("9000").respond(ACTIVE_3);
        verify(sessionId, PIN).andExpect(status().isOk());

        // e.g. another PC/SC program re-selected the applet between requests
        fake.respond(ACTIVE_3).respond("6982");
        profile(sessionId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
        int sent = fake.sentHex().size();
        fake.respond(ACTIVE_3);
        profile(sessionId).andExpect(status().isConflict());
        assertThat(fake.sentHex()).hasSize(sent + 1).last().isEqualTo(GET_STATUS);
    }

    @Test
    void malformedProfile_isCardResponseInvalid() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3).respond("9000").respond(ACTIVE_3);
        verify(sessionId, PIN).andExpect(status().isOk());

        byte[] bad = ProfileCodec.encode(PROFILE);
        bad[96] = (byte) 0xAB;   // not BCD
        fake.respond(ACTIVE_3).respond(HexFormat.of().formatHex(bad) + "9000");
        profile(sessionId).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_RESPONSE_INVALID"));
        fake.respond(ACTIVE_3).respond("00".repeat(99) + "9000");
        profile(sessionId).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_RESPONSE_INVALID"));
    }

    @Test
    void swappedCard_closesTheSession_beforeAnyPinIsSent() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond("01 03 05 0A0B0C0D0E0F1011 9000");
        verify(sessionId, PIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_MISMATCH"));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80200000"));
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void invalidPinFormat_isRejectedBeforeTheCard_andStudentIsForbidden() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        String body = verify(sessionId, "12ab").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("pin"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("12ab");
        verify(sessionId, "1234567").andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/card-sessions/{id}/verify-pin", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        assertThat(fake.sentHex()).hasSize(2);

        data.studentWithAccount("PIN0001", "pin-student");
        mvc.perform(get("/api/v1/card-sessions/{id}/profile", sessionId).with(httpBasic("pin-student", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private String openSession(String status) throws Exception {
        fake.respond("9000").respond(status);
        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(body).path("data").path("sessionId").asString();
    }

    private ResultActions verify(String sessionId, String pin) throws Exception {
        return mvc.perform(post("/api/v1/card-sessions/{id}/verify-pin", sessionId)
                .with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"" + pin + "\"}"));
    }

    private ResultActions profile(String sessionId) throws Exception {
        return mvc.perform(get("/api/v1/card-sessions/{id}/profile", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)));
    }

    private static String profileResponse() {
        return HexFormat.of().formatHex(ProfileCodec.encode(PROFILE)) + "9000";
    }

    private static String ascii(String digits) {
        return HexFormat.of().withUpperCase().formatHex(digits.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
}
