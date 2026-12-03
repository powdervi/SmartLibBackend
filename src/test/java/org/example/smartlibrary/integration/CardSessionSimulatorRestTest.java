package org.example.smartlibrary.integration;

import org.example.smartlibrary.cardgateway.transport.PcscApduTransport;
import org.example.smartlibrary.cardgateway.transport.PcscProperties;
import org.example.smartlibrary.support.SimulatorRestSupport;
import org.example.smartlibrary.support.TestSchemaInitializer;
import org.example.smartlibrary.support.TracingApduTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import javax.smartcardio.TerminalFactory;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * REAL simulator, REAL REST: HTTP server on a random port, HTTP Basic, MySQL test schema, and the PC/SC transport
 * to the JCIDE/JAVACOS card in "JAVACOS Virtual Contact Reader 0" (no fake transport). Read-only: only SELECT and
 * GET_STATUS are sent; closing a session resets the card, which changes no applet data.
 * Opt-in: SMARTLIB_PCSC_IT=true, DB_PASSWORD set, JCIDE running with "Enable PCSC Interface" and the applet installed.
 * Idle timeout and reader-lock wait are shortened so the timeout and busy cases run in seconds.
 */
@EnabledIfEnvironmentVariable(named = "SMARTLIB_PCSC_IT", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.card.pcsc.enabled=true",
        "app.card.pcsc.reader-lock-timeout=2s",
        "app.card.session.idle-timeout=4s",
        "app.card.session.sweep-interval=1s"
})
@ActiveProfiles("test")
@Import({TestSchemaInitializer.class, CardSessionSimulatorRestTest.Tracing.class})
class CardSessionSimulatorRestTest extends SimulatorRestSupport {

    private static final String SELECT = "00A4040006F04C49420001";
    private static final String GET_STATUS = "800400000B";

    @TestConfiguration
    static class Tracing {
        @Bean
        @Primary
        TracingApduTransport tracingApduTransport(PcscProperties properties) {
            return new TracingApduTransport(new PcscApduTransport(properties, TerminalFactory.getDefault()));
        }
    }

    @Autowired
    private TracingApduTransport apdus;

    @BeforeEach
    void clearTrace() {
        apdus.clear();
    }

    @Test
    void virtualReaders_listTheRealPcscReaders() throws Exception {
        Reply r = call("GET", "/api/v1/virtual-readers", admin, null);

        assertThat(r.status()).isEqualTo(200);
        JsonNode contact = reader(r.json(), "JAVACOS Virtual Contact Reader 0");
        assertThat(contact.path("cardPresent").asBoolean()).isTrue();
        assertThat(contact.path("configured").asBoolean()).isTrue();
        assertThat(apdus.exchanges()).isEmpty();
    }

    @Test
    void open_status_close_onOneRealCardConnection() throws Exception {
        Reply opened = call("POST", "/api/v1/card-sessions", admin, null);

        assertThat(opened.status()).isEqualTo(201);
        JsonNode data = opened.json().path("data");
        String sessionId = data.path("sessionId").asString();
        assertThat(UUID.fromString(sessionId)).isNotNull();
        assertThat(data.path("readerName").asString()).isEqualTo("JAVACOS Virtual Contact Reader 0");
        assertThat(data.path("connectionStatus").asString()).isEqualTo("CONNECTED");
        assertThat(data.path("idleExpiresAt").isMissingNode()).isFalse();
        assertBlankCard(data.path("status"));
        assertThat(apdus.exchanges()).containsExactly(
                SELECT + " -> 9000",
                GET_STATUS + " -> 00030500000000000000009000");

        apdus.clear();
        Reply status = call("GET", "/api/v1/card-sessions/" + sessionId + "/status", admin, null);
        assertThat(status.status()).isEqualTo(200);
        assertBlankCard(status.json().path("data"));
        // Same connection: no new SELECT, the applet stays selected between HTTP requests.
        assertThat(apdus.exchanges()).containsExactly(GET_STATUS + " -> 00030500000000000000009000");

        assertThat(call("DELETE", "/api/v1/card-sessions/" + sessionId, admin, null).status()).isEqualTo(204);
        assertError(call("GET", "/api/v1/card-sessions/" + sessionId + "/status", admin, null),
                404, "CARD_SESSION_NOT_FOUND");
        assertError(call("DELETE", "/api/v1/card-sessions/" + sessionId, admin, null), 404, "CARD_SESSION_NOT_FOUND");
        assertThat(apdus.exchanges()).hasSize(1);
    }

    @Test
    void readerIsExclusive_secondSessionIsBusy_untilTheFirstIsClosed() throws Exception {
        String first = openSession();

        assertError(call("POST", "/api/v1/card-sessions", admin, null), 409, "CARD_READER_BUSY");

        assertThat(call("DELETE", "/api/v1/card-sessions/" + first, admin, null).status()).isEqualTo(204);
        String second = openSession();
        assertThat(second).isNotEqualTo(first);
        assertThat(call("DELETE", "/api/v1/card-sessions/" + second, admin, null).status()).isEqualTo(204);
    }

    @Test
    void idleSession_isClosedByTheSweeper_andTheReaderIsReleased() throws Exception {
        String sessionId = openSession();

        Thread.sleep(6_500); // idle-timeout 4s + sweep every 1s

        assertError(call("GET", "/api/v1/card-sessions/" + sessionId + "/status", admin, null),
                404, "CARD_SESSION_NOT_FOUND");
        String next = openSession();
        assertThat(call("DELETE", "/api/v1/card-sessions/" + next, admin, null).status()).isEqualTo(204);
    }

    @Test
    void unknownSession_unknownCard_unknownReader() throws Exception {
        assertError(call("GET", "/api/v1/card-sessions/" + UUID.randomUUID() + "/status", admin, null),
                404, "CARD_SESSION_NOT_FOUND");
        assertError(call("POST", "/api/v1/card-sessions", admin, "{\"cardId\":999999999}"), 404, "CARD_NOT_FOUND");
        assertError(call("POST", "/api/v1/card-sessions", admin, "{\"readerName\":\"Other Reader\"}"),
                404, "CARD_READER_NOT_FOUND");
        assertThat(apdus.exchanges()).isEmpty();
    }

    @Test
    void security_noCredentials_wrongPassword_student_neverReachTheCard() throws Exception {
        Reply anonymous = call("POST", "/api/v1/card-sessions", null, null);
        assertError(anonymous, 401, "AUTHENTICATION_REQUIRED");
        assertError(call("POST", "/api/v1/card-sessions", admin.withPassword("not-the-password"), null),
                401, "INVALID_CREDENTIALS");
        assertError(call("POST", "/api/v1/card-sessions", student, null), 403, "ACCESS_DENIED");
        assertError(call("GET", "/api/v1/virtual-readers", student, null), 403, "ACCESS_DENIED");
        String sessionId = openSession();
        assertError(call("GET", "/api/v1/card-sessions/" + sessionId + "/status", student, null), 403, "ACCESS_DENIED");
        assertError(call("DELETE", "/api/v1/card-sessions/" + sessionId, student, null), 403, "ACCESS_DENIED");

        // Only the admin's own open touched the card; the student's DELETE did not close it.
        assertThat(apdus.exchanges()).containsExactly(SELECT + " -> 9000",
                GET_STATUS + " -> 00030500000000000000009000");
        assertThat(call("GET", "/api/v1/card-sessions/" + sessionId + "/status", admin, null).status()).isEqualTo(200);
        assertThat(call("DELETE", "/api/v1/card-sessions/" + sessionId, admin, null).status()).isEqualTo(204);
    }

    private String openSession() throws Exception {
        Reply r = call("POST", "/api/v1/card-sessions", admin, null);
        assertThat(r.status()).isEqualTo(201);
        return r.json().path("data").path("sessionId").asString();
    }

    private static void assertBlankCard(JsonNode status) {
        assertThat(status.path("cardUid").asString()).isEqualTo("0000000000000000");
        assertThat(status.path("appletState").asString()).isEqualTo("BLANK");
        assertThat(status.path("pinTriesLeft").asInt()).isEqualTo(3);
        assertThat(status.path("pukTriesLeft").asInt()).isEqualTo(5);
        assertThat(status.path("readAt").isMissingNode()).isFalse();
        assertThat(status.path("cardId").isMissingNode() || status.path("cardId").isNull()).isTrue();
    }

    static void assertError(Reply r, int httpStatus, String code) {
        assertThat(r.status()).isEqualTo(httpStatus);
        assertThat(r.json().path("error").path("code").asString()).isEqualTo(code);
        assertThat(r.json().path("error").path("requestId").asString()).isNotBlank();
    }

    private static JsonNode reader(JsonNode body, String name) {
        for (JsonNode r : body.path("data")) {
            if (name.equals(r.path("name").asString())) {
                return r;
            }
        }
        throw new AssertionError("reader not listed: " + name);
    }
}
