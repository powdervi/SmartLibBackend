package org.example.smartlibrary.integration;

import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.support.IntegrationTest;
import org.example.smartlibrary.support.TestData;
import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;
import org.example.smartlibrary.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real HTTP Basic authentication against the users table, through the full Spring Security chain. */
@IntegrationTest
class AuthSecurityIntegrationTest {

    private static final String ME = "/api/v1/auth/me";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TestData data;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private User admin;
    private Student student;

    @BeforeEach
    void setUp() {
        admin = data.admin("it-admin");
        student = data.studentWithAccount("IT0001", "it-student");
    }

    @Test
    void correctCredentials_returnAccountRoleAndStudentId() throws Exception {
        mvc.perform(get(ME).with(httpBasic("it-student", TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.data.username").value("it-student"))
                .andExpect(jsonPath("$.data.role").value("STUDENT"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.studentId").value(student.getId()))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist());

        // Bulk UPDATE bypasses the persistence context, so read the column directly.
        assertThat(jdbc.queryForObject("SELECT last_login_at FROM users WHERE username = ?", java.sql.Timestamp.class, "it-student"))
                .isNotNull();
    }

    @Test
    void adminLogin_hasNoStudentId() throws Exception {
        mvc.perform(get(ME).with(httpBasic("it-admin", TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("ADMIN"))
                .andExpect(jsonPath("$.data.studentId").doesNotExist());
    }

    @Test
    void wrongPassword_is401InvalidCredentials() throws Exception {
        mvc.perform(get(ME).with(httpBasic("it-student", "not-the-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.error.requestId").isNotEmpty());
    }

    @Test
    void unknownUsername_isIndistinguishableFromWrongPassword() throws Exception {
        mvc.perform(get(ME).with(httpBasic("nobody-here", TestData.PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.error.message").value("Invalid username or password"));
    }

    @Test
    void missingAuthorizationHeader_is401WithBasicChallenge() throws Exception {
        mvc.perform(get(ME))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Basic")))
                .andExpect(jsonPath("$.error.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void malformedBasicHeader_is401() throws Exception {
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Basic not-base64!!"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void lockedAccount_withCorrectPassword_is401AccountLocked() throws Exception {
        data.user("it-locked", UserRole.STUDENT, UserStatus.LOCKED);

        mvc.perform(get(ME).with(httpBasic("it-locked", TestData.PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_LOCKED"));
    }

    @Test
    void lockedAccount_withWrongPassword_doesNotRevealLockStatus() throws Exception {
        data.user("it-locked2", UserRole.STUDENT, UserStatus.LOCKED);

        mvc.perform(get(ME).with(httpBasic("it-locked2", "wrong-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void disabledAccount_is401AccountDisabled() throws Exception {
        data.user("it-disabled", UserRole.ADMIN, UserStatus.DISABLED);

        mvc.perform(get(ME).with(httpBasic("it-disabled", TestData.PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void studentCallingAdminApi_is403() throws Exception {
        mvc.perform(post("/api/v1/users").with(httpBasic("it-student", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"x-user","password":"secret-pass-1","role":"ADMIN"}"""))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        assertThat(userRepository.existsByUsername("x-user")).isFalse();

        mvc.perform(get("/api/v1/students").with(httpBasic("it-student", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCallingStudentOnlyEndpoint_is403() throws Exception {
        mvc.perform(get("/api/v1/students/me").with(httpBasic("it-admin", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCallingAdminApi_succeeds() throws Exception {
        mvc.perform(get("/api/v1/students").with(httpBasic("it-admin", TestData.PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void successfulLogin_grantsNothingToLaterRequestsWithoutCredentials() throws Exception {
        mvc.perform(get(ME).with(httpBasic("it-student", TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        mvc.perform(get("/api/v1/students/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void lockingAnAccount_takesEffectOnItsNextRequest() throws Exception {
        mvc.perform(get(ME).with(httpBasic("it-student", TestData.PASSWORD))).andExpect(status().isOk());

        mvc.perform(patch("/api/v1/users/{id}/status", student.getUserId())
                        .with(httpBasic("it-admin", TestData.PASSWORD))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"LOCKED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("LOCKED"));

        mvc.perform(get(ME).with(httpBasic("it-student", TestData.PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_LOCKED"));
    }

    @Test
    void endpointWithoutAnExplicitRule_isDeniedByDefault() throws Exception {
        mvc.perform(get("/api/v1/books").with(httpBasic("it-admin", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
    }

    @Test
    void requestIdIsEchoedWhenWellFormed() throws Exception {
        mvc.perform(get(ME).header("X-Request-Id", "android-req-0001"))
                .andExpect(header().string("X-Request-Id", "android-req-0001"))
                .andExpect(jsonPath("$.error.requestId").value("android-req-0001"));
    }
}
