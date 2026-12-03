package org.example.smartlibrary.integration;

import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.transport.ApduTransport;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Delivery;
import org.example.smartlibrary.cardgateway.transport.CardTransportException.Reason;
import org.example.smartlibrary.support.FakeApduTransport;
import org.example.smartlibrary.support.IntegrationTest;
import org.example.smartlibrary.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** REST + security + DB lookup for card sessions, with a FAKE transport (this is NOT the simulator). */
@IntegrationTest
@Import(CardSessionIntegrationTest.FakeTransportConfig.class)
class CardSessionIntegrationTest {

    private static final String ADMIN = "cs-admin";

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
        data.studentWithAccount("CS0001", "cs-student");
    }

    @Test
    void open_readStatusAgain_close_onOneCardConnection() throws Exception {
        var student = data.studentWithAccount("CS0002", "cs-owner");
        long cardId = data.card(student.getId(), "0102030405060708", "ISSUED", "ACTIVE");
        fake.respond("9000").respond("01 03 05 0102030405060708 9000")
                .respond("01 02 05 0102030405060708 9000");

        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"cardId\":" + cardId + "}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.connectionStatus").value("CONNECTED"))
                .andExpect(jsonPath("$.data.readerName").value("Fake Reader"))
                .andExpect(jsonPath("$.data.status.appletState").value("ACTIVE"))
                .andExpect(jsonPath("$.data.status.cardUid").value("0102030405060708"))
                .andExpect(jsonPath("$.data.status.cardId").value(cardId))
                .andExpect(jsonPath("$.data.status.studentId").value(student.getId()))
                .andExpect(jsonPath("$.data.status.readAt").exists())
                .andReturn().getResponse().getContentAsString();
        String sessionId = JsonMapper.builder().build().readTree(body).path("data").path("sessionId").asString();

        mvc.perform(get("/api/v1/card-sessions/{id}/status", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pinTriesLeft").value(2));
        assertThat(fake.sentHex()).containsExactly("00A4040006F04C49420001", "800400000B", "800400000B");
        assertThat(fake.openSessionCount()).isEqualTo(1);

        mvc.perform(delete("/api/v1/card-sessions/{id}", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isNoContent());
        assertThat(fake.allSessionsClosed()).isTrue();
        mvc.perform(get("/api/v1/card-sessions/{id}/status", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_SESSION_NOT_FOUND"));
    }

    @Test
    void anotherAdmin_cannotReadOrCloseTheSession_ownerKeepsIt_andCloseReleasesTheReader() throws Exception {
        data.admin("cs-admin-b");
        fake.respond("9000").respond("00 03 05 0000000000000000 9000")
                .respond("00 03 05 0000000000000000 9000");
        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String sessionId = JsonMapper.builder().build().readTree(body).path("data").path("sessionId").asString();

        mvc.perform(get("/api/v1/card-sessions/{id}/status", sessionId).with(httpBasic("cs-admin-b", TestData.PASSWORD)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_SESSION_NOT_FOUND"));
        mvc.perform(delete("/api/v1/card-sessions/{id}", sessionId).with(httpBasic("cs-admin-b", TestData.PASSWORD)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_SESSION_NOT_FOUND"));
        // Admin B also cannot take the reader while A holds it.
        mvc.perform(post("/api/v1/card-sessions").with(httpBasic("cs-admin-b", TestData.PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_READER_BUSY"));
        assertThat(fake.sentHex()).containsExactly("00A4040006F04C49420001", "800400000B");
        assertThat(fake.allSessionsClosed()).isFalse();

        mvc.perform(get("/api/v1/card-sessions/{id}/status", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/card-sessions/{id}", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isNoContent());
        assertThat(fake.allSessionsClosed()).isTrue();

        fake.respond("9000").respond("00 03 05 0000000000000000 9000");
        mvc.perform(post("/api/v1/card-sessions").with(httpBasic("cs-admin-b", TestData.PASSWORD)))
                .andExpect(status().isCreated());
    }

    @Test
    void blankCard_hasNoRegisteredRecord() throws Exception {
        fake.respond("9000").respond("00 03 05 0000000000000000 9000");

        mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status.appletState").value("BLANK"))
                .andExpect(jsonPath("$.data.status.cardId").doesNotExist());
    }

    @Test
    void wrongCardInReader_isRefused_andConnectionReleased() throws Exception {
        var student = data.studentWithAccount("CS0003", "cs-other");
        long cardId = data.card(student.getId(), "AAAAAAAAAAAAAAAA", "ISSUED", "ACTIVE");
        fake.respond("9000").respond("01 03 05 0102030405060708 9000");

        mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"cardId\":" + cardId + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_MISMATCH"));
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void appletMissing_is502WithStatusWord_andConnectionReleased() throws Exception {
        fake.respond("6A82");

        mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("CARD_APPLET_NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value(containsString("SW=6A82")));
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void lostResponse_closesSession_andReports504() throws Exception {
        fake.respond("9000").respond("01 03 05 0102030405060708 9000")
                .failTransmit(new CardTransportException(Reason.TIMEOUT, Delivery.POSSIBLY_DELIVERED, "t", null));
        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andReturn().getResponse().getContentAsString();
        String sessionId = JsonMapper.builder().build().readTree(body).path("data").path("sessionId").asString();

        mvc.perform(get("/api/v1/card-sessions/{id}/status", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.error.code").value("CARD_TIMEOUT"));
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void cardSwappedBehindSession_isDetected() throws Exception {
        fake.respond("9000").respond("01 03 05 0102030405060708 9000")
                .respond("01 03 05 1111111111111111 9000");
        String body = mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andReturn().getResponse().getContentAsString();
        String sessionId = JsonMapper.builder().build().readTree(body).path("data").path("sessionId").asString();

        mvc.perform(get("/api/v1/card-sessions/{id}/status", sessionId).with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_MISMATCH"));
        assertThat(fake.allSessionsClosed()).isTrue();
    }

    @Test
    void noCard_is409_disabledTransport_is503() throws Exception {
        fake.failOpen(CardTransportException.notSent(Reason.CARD_NOT_PRESENT, "no card"));
        mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_PRESENT"));

        fake.failOpen(CardTransportException.notSent(Reason.TRANSPORT_DISABLED, "off"));
        mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("CARD_READER_UNAVAILABLE"));
    }

    @Test
    void unknownReaderName_is404() throws Exception {
        mvc.perform(post("/api/v1/card-sessions").with(httpBasic(ADMIN, TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"readerName\":\"Other\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_READER_NOT_FOUND"));
    }

    @Test
    void readersAreListed() throws Exception {
        mvc.perform(get("/api/v1/virtual-readers").with(httpBasic(ADMIN, TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("Fake Reader"))
                .andExpect(jsonPath("$.data[0].cardPresent").value(true));
    }

    @Test
    void student_cannotUseCardSessionsOrReaders() throws Exception {
        mvc.perform(post("/api/v1/card-sessions").with(httpBasic("cs-student", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/virtual-readers").with(httpBasic("cs-student", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/card-sessions/x/status").with(httpBasic("cs-student", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
    }
}
