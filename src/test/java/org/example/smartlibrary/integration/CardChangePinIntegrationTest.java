package org.example.smartlibrary.integration;

import org.example.smartlibrary.cardgateway.dto.ChangePinRequest;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Delivery;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.support.FakeApduTransport;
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
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CHANGE_PIN over REST (M3-PIN) with a FAKE transport, NOT the simulator: VERIFY_PIN(old) → CHANGE_PIN in one exclusive
 * unit on the session's card, MySQL card check first, status words mapped, a lost response is UNKNOWN and nothing is
 * ever resent or probed, no PIN in responses or logs. Passing here does not prove the JCIDE end-to-end flow.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@Import(CardChangePinIntegrationTest.FakeTransportConfig.class)
class CardChangePinIntegrationTest {

    private static final String ADMIN = "cp-admin";
    private static final String OLD = "482915";
    private static final String NEW = "7306";
    private static final String UID = "F102030405060708";
    private static final String ACTIVE_3 = "01 03 05 " + UID + " 9000";
    private static final String GET_STATUS = "800400000B";
    private static final String VERIFY_OLD = "8020000006" + ascii(OLD);
    private static final String CHANGE = "802400000C06" + ascii(OLD) + "04" + ascii(NEW);
    private static final String GET_INFO = "8030000064";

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
    private User admin;
    private long cardId;

    @BeforeEach
    void setUp() {
        sessions.closeAll();
        fake = (FakeApduTransport) transport;
        fake.reset();
        admin = data.admin(ADMIN);
        Student student = data.student("CP0001", "Change Pin");
        cardId = data.card(student.getId(), UID, "ISSUED", "ACTIVE");
    }

    @Test
    void verifyThenChangePin_inOneUnit_inOrder_noPinEchoedOrLogged_sessionStaysVerified(CapturedOutput output)
            throws Exception {
        String hashBefore = passwordHash();
        String sessionId = openSession(ACTIVE_3);

        fake.respond(ACTIVE_3).respond("9000").respond("9000").respond(ACTIVE_3);
        String body = change(sessionId, OLD, NEW)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.cardUid").value(UID))
                .andExpect(jsonPath("$.data.cardId").value(cardId))
                .andExpect(jsonPath("$.data.appletState").value("ACTIVE"))
                .andExpect(jsonPath("$.data.pinTriesLeft").value(3))
                .andExpect(jsonPath("$.data.pinVerified").value(true))
                .andExpect(jsonPath("$.data.changedAt").exists())
                .andReturn().getResponse().getContentAsString();

        assertThat(fake.sentHex()).endsWith(GET_STATUS, VERIFY_OLD, CHANGE, GET_STATUS);
        assertThat(fake.sentHex()).filteredOn(hex -> hex.startsWith("80A4") || hex.startsWith("00A4")).hasSize(1);
        assertThat(fake.exclusiveLog()).endsWith("BEGIN", "APDU", "APDU", "APDU", "APDU", "END");
        assertThat(fake.exclusiveHeld()).isFalse();
        assertThat(body).doesNotContain(OLD).doesNotContain(NEW);
        assertThat(output.getAll()).doesNotContain(OLD).doesNotContain(NEW)
                .doesNotContain(ascii(OLD)).doesNotContain(ascii(NEW));
        // The Android login password is untouched; nothing is journaled with a PIN.
        assertThat(passwordHash()).isEqualTo(hashBefore);
        mvc.perform(get("/api/v1/auth/me").with(httpBasic(ADMIN, TestData.PASSWORD))).andExpect(status().isOk());

        // Same session, no new VERIFY: GET_INFO is allowed (applet re-verified with the new PIN).
        fake.respond(ACTIVE_3).respond("6982");
        mvc.perform(get("/api/v1/card-sessions/{id}/profile", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)));
        assertThat(fake.sentHex()).last().isEqualTo(GET_INFO);
    }

    @Test
    void wrongOldPin_failsAtVerify_andChangePinIsNeverSent() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3).respond("63C2");

        change(sessionId, OLD, NEW)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_INCORRECT"))
                .andExpect(jsonPath("$.error.details.pinTriesLeft").value(2));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80240000"));
        assertThat(fake.sentHex()).filteredOn(VERIFY_OLD::equals).hasSize(1);   // not retried

        fake.respond("01 02 05 " + UID + " 9000");
        mvc.perform(get("/api/v1/card-sessions/{id}/profile", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));
    }

    @Test
    void unknownOrForeignSession_sendsNoApdu() throws Exception {
        change("no-such-session", OLD, NEW).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_SESSION_NOT_FOUND"));
        assertThat(fake.sentHex()).isEmpty();

        String sessionId = openSession(ACTIVE_3);
        int sent = fake.sentHex().size();
        data.admin("cp-other-admin");
        mvc.perform(post("/api/v1/card-sessions/{id}/change-pin", sessionId)
                        .with(httpBasic("cp-other-admin", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON).content(json(OLD, NEW)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_SESSION_NOT_FOUND"));
        data.studentWithAccount("CP0002", "cp-student");
        mvc.perform(post("/api/v1/card-sessions/{id}/change-pin", sessionId)
                        .with(httpBasic("cp-student", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON).content(json(OLD, NEW)))
                .andExpect(status().isForbidden());
        assertThat(fake.sentHex()).hasSize(sent);
    }

    @Test
    void cardNotInMySql_orNotIssuedActive_isRefusedBeforeAnyPin() throws Exception {
        String other = "0A0B0C0D0E0F1011";
        String sessionId = openSession("01 03 05 " + other + " 9000");
        fake.respond("01 03 05 " + other + " 9000");
        change(sessionId, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_REGISTERED"))
                .andExpect(jsonPath("$.error.details.cardUid").value(other));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80200000") || hex.startsWith("80240000"));

        jdbc.update("UPDATE cards SET management_status = 'REVOKED' WHERE id = ?", cardId);
        String revoked = openSessionAfterClose(sessionId, ACTIVE_3);
        fake.respond(ACTIVE_3);
        change(revoked, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_ACTIVE"))
                .andExpect(jsonPath("$.error.details.managementStatus").value("REVOKED"));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80200000") || hex.startsWith("80240000"));
    }

    @Test
    void swappedCard_closesTheSession_beforeAnyPin() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond("01 03 05 0A0B0C0D0E0F1011 9000");
        change(sessionId, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_MISMATCH"));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80200000") || hex.startsWith("80240000"));
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void blankBlockedOrDestroyedCard_isRefusedWithoutVerify() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond("02 00 05 " + UID + " 9000");
        change(sessionId, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_BLOCKED"));
        fake.respond("03 00 00 " + UID + " 9000");
        change(sessionId, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_DESTROYED"));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80200000") || hex.startsWith("80240000"));

        String blank = openSessionAfterClose(sessionId, "00 03 05 0000000000000000 9000");
        fake.respond("00 03 05 0000000000000000 9000");
        change(blank, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_ISSUED"));
        assertThat(fake.sentHex()).noneMatch(hex -> hex.startsWith("80200000") || hex.startsWith("80240000"));
    }

    @Test
    void invalidOrSameNewPin_isRejectedBeforeTheCard_withoutEchoingIt() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        int sent = fake.sentHex().size();

        String body = change(sessionId, OLD, OLD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("newPin"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(OLD);
        body = change(sessionId, OLD, "12ab").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("newPin"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("12ab").doesNotContain(OLD);
        change(sessionId, OLD, "1234567").andExpect(status().isBadRequest());
        change(sessionId, "123", NEW).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/card-sessions/{id}/change-pin", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content("{\"oldPin\":\"" + OLD + "\"}"))
                .andExpect(status().isBadRequest());
        assertThat(fake.sentHex()).hasSize(sent);
    }

    @Test
    void readerGoneBeforeTheUnit_noApdu_pinUnchanged() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        int sent = fake.sentHex().size();
        fake.failBeginExclusive(CardTransportException.notSent(Reason.CARD_NOT_PRESENT, "card removed"));
        change(sessionId, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_PRESENT"));
        assertThat(fake.sentHex()).hasSize(sent);
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void cardRefusesChangePin_swMapped_pinUnchanged_neverResent() throws Exception {
        String sessionId = openSession(ACTIVE_3);

        fake.respond(ACTIVE_3).respond("9000").respond("6A80");
        change(sessionId, OLD, NEW).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_COMMAND_REJECTED"))
                .andExpect(jsonPath("$.error.details.sw").value("6A80"))
                .andExpect(jsonPath("$.error.details.pinChanged").value(false));

        fake.respond(ACTIVE_3).respond("9000").respond("63C1");
        change(sessionId, OLD, NEW).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_INCORRECT"))
                .andExpect(jsonPath("$.error.details.pinTriesLeft").value(1));

        fake.respond(ACTIVE_3).respond("9000").respond("6983");
        change(sessionId, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_BLOCKED"));

        fake.respond(ACTIVE_3).respond("9000").respond("6982");
        change(sessionId, OLD, NEW).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_NOT_VERIFIED"));

        // One CHANGE_PIN per request: four requests, four commands, no automatic retry.
        assertThat(fake.sentHex()).filteredOn(CHANGE::equals).hasSize(4);
    }

    @Test
    void lostResponseAfterChangePinSent_isUnknown_sessionClosed_noRetryNoProbe() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3).respond("9000").failTransmit(new CardTransportException(Reason.TIMEOUT,
                Delivery.POSSIBLY_DELIVERED, "no response", null));

        String body = change(sessionId, OLD, NEW).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_PIN_CHANGE_UNKNOWN"))
                .andExpect(jsonPath("$.error.details.outcome").value("UNKNOWN"))
                .andExpect(jsonPath("$.error.details.cardUid").value(UID))
                .andExpect(jsonPath("$.error.details.cardId").value(cardId))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(OLD).doesNotContain(NEW);

        assertThat(fake.sentHex()).endsWith(GET_STATUS, VERIFY_OLD, CHANGE);   // nothing after the lost command
        assertThat(fake.allSessionsClosed()).isTrue();
        int sent = fake.sentHex().size();
        change(sessionId, OLD, NEW).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_SESSION_NOT_FOUND"));
        assertThat(fake.sentHex()).hasSize(sent);
    }

    @Test
    void changePinNotSent_isATransportError_pinUnchanged() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3).respond("9000")
                .failTransmit(CardTransportException.notSent(Reason.IO_ERROR, "write failed before sending"));
        change(sessionId, OLD, NEW).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_COMMUNICATION_FAILED"))
                .andExpect(jsonPath("$.error.details.pinChanged").value(false));
        assertThat(fake.sentHex()).filteredOn(CHANGE::equals).hasSize(1);
    }

    @Test
    void changeSucceededButReadBackLost_isStillSuccess_withoutTries() throws Exception {
        String sessionId = openSession(ACTIVE_3);
        fake.respond(ACTIVE_3).respond("9000").respond("9000")
                .failTransmit(new CardTransportException(Reason.IO_ERROR, Delivery.POSSIBLY_DELIVERED, "gone", null));
        change(sessionId, OLD, NEW).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.pinTriesLeft").doesNotExist())
                .andExpect(jsonPath("$.data.pinVerified").value(false));
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void requestToString_isRedacted() {
        ChangePinRequest request = new ChangePinRequest(OLD.toCharArray(), NEW.toCharArray());
        assertThat(request.toString()).doesNotContain(OLD).doesNotContain(NEW).contains("***");
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private String openSession(String status) throws Exception {
        fake.respond("9000").respond(status);
        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(body).path("data").path("sessionId").asString();
    }

    private String openSessionAfterClose(String sessionId, String status) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/card-sessions/{id}", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)));
        return openSession(status);
    }

    private ResultActions change(String sessionId, String oldPin, String newPin) throws Exception {
        return mvc.perform(post("/api/v1/card-sessions/{id}/change-pin", sessionId)
                .with(httpBasic(ADMIN, TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(json(oldPin, newPin)));
    }

    private String passwordHash() {
        return jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, admin.getId());
    }

    private static String json(String oldPin, String newPin) {
        return "{\"oldPin\":\"" + oldPin + "\",\"newPin\":\"" + newPin + "\"}";
    }

    private static String ascii(String digits) {
        return HexFormat.of().withUpperCase().formatHex(digits.getBytes(StandardCharsets.US_ASCII));
    }
}
