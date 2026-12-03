package org.example.smartlibrary.support;

import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;
import org.example.smartlibrary.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Base for REAL simulator REST tests: a real HTTP server (random port), real HTTP Basic, the real PC/SC
 * transport and the MySQL test schema. Test accounts get a fresh SecureRandom password per run (never a
 * fixed one, never printed) and are deleted after each test, because requests run on server threads and
 * cannot be rolled back. Request/response lines are printed for the report without the Authorization header.
 */
public abstract class SimulatorRestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();

    @LocalServerPort
    private int port;
    @Autowired
    private UserRepository users;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    protected CardSessionManager sessions;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Long> createdUserIds = new ArrayList<>();

    protected Account admin;
    protected Account student;

    protected record Account(String username, String password) {
        public Account withPassword(String other) {
            return new Account(username, other);
        }
    }

    protected record Reply(int status, String body, JsonNode json) {
    }

    @BeforeEach
    void createAccounts() {
        sessions.closeAll();
        admin = account(UserRole.ADMIN);
        student = account(UserRole.STUDENT);
    }

    @AfterEach
    void deleteAccounts() {
        sessions.closeAll();
        createdUserIds.forEach(users::deleteById);
        createdUserIds.clear();
    }

    private Account account(UserRole role) {
        String username = "sim-" + role.name().toLowerCase() + "-" + HexFormat.of().formatHex(bytes(4));
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(18));
        User user = User.create(username, encoder.encode(password), role);
        user.changeStatus(UserStatus.ACTIVE);
        createdUserIds.add(users.saveAndFlush(user).getId());
        return new Account(username, password);
    }

    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    protected Reply call(String method, String path, Account who, String jsonBody) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .method(method, jsonBody == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(jsonBody));
        if (jsonBody != null) {
            req.header("Content-Type", "application/json");
        }
        if (who != null) {
            String token = Base64.getEncoder().encodeToString(
                    (who.username() + ":" + who.password()).getBytes(StandardCharsets.UTF_8));
            req.header("Authorization", "Basic " + token);
        }
        HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        String role = who == null ? "anonymous" : who.username().startsWith("sim-admin") ? "ADMIN" : "STUDENT";
        System.out.println("REST " + method + " " + path + (jsonBody == null ? "" : " " + jsonBody)
                + "  [Basic " + role + "]\n  -> " + res.statusCode() + " " + res.body());
        JsonNode json = res.body().isBlank() ? null : JSON.readTree(res.body());
        return new Reply(res.statusCode(), res.body(), json);
    }
}
