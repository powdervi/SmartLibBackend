package org.example.smartlibrary.integration;

import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.example.smartlibrary.support.IntegrationTest;
import org.example.smartlibrary.support.TestData;
import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class UserManagementIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TestData data;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private User admin;

    @BeforeEach
    void setUp() {
        admin = data.admin("um-admin");
    }

    @Test
    void createStudentAccount_linksProfile_storesBcryptHash_andCanLogIn() throws Exception {
        Student profile = data.student("UM0001", "Profile Owner");

        createUser("""
                {"username":"UM.Student","password":"student-pass-1","role":"STUDENT","studentId":%d}"""
                .formatted(profile.getId()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.username").value("um.student"))
                .andExpect(jsonPath("$.data.role").value("STUDENT"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.studentId").value(profile.getId()))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());

        User saved = userRepository.findByUsername("um.student").orElseThrow();
        assertThat(saved.getPasswordHash()).startsWith("$2").doesNotContain("student-pass-1");
        assertThat(passwordEncoder.matches("student-pass-1", saved.getPasswordHash())).isTrue();
        assertThat(studentRepository.findById(profile.getId()).orElseThrow().getUserId()).isEqualTo(saved.getId());

        mvc.perform(get("/api/v1/students/me").with(httpBasic("um.student", "student-pass-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.studentCode").value("UM0001"));
    }

    @Test
    void createStudentAccount_forAlreadyLinkedProfile_is409AndCreatesNothing() throws Exception {
        Student linked = data.studentWithAccount("UM0002", "um-first");

        createUser("""
                {"username":"um-second","password":"student-pass-1","role":"STUDENT","studentId":%d}"""
                .formatted(linked.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STUDENT_ALREADY_LINKED"));
    }

    @Test
    void createStudentAccount_withoutProfile_is422() throws Exception {
        createUser("""
                {"username":"um-orphan","password":"student-pass-1","role":"STUDENT"}""")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("STUDENT_ACCOUNT_REQUIRES_PROFILE"));
    }

    @Test
    void createStudentAccount_forUnknownProfile_is404() throws Exception {
        createUser("""
                {"username":"um-ghost","password":"student-pass-1","role":"STUDENT","studentId":987654321}""")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STUDENT_NOT_FOUND"));
    }

    @Test
    void duplicateUsername_differingOnlyInCase_is409() throws Exception {
        createUser("""
                {"username":"UM-ADMIN","password":"admin-pass-11","role":"ADMIN"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("USERNAME_ALREADY_EXISTS"));
    }

    @Test
    void invalidBody_is400WithFieldErrors() throws Exception {
        createUser("""
                {"username":"a b","password":"short","role":"ADMIN"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[*].field").value(hasItems("username", "password")));
    }

    @Test
    void unknownRoleValue_is400() throws Exception {
        createUser("""
                {"username":"um-librarian","password":"secret-pass-1","role":"LIBRARIAN"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void updateStatus_unknownUser_is404() throws Exception {
        updateStatus(987654321L, "LOCKED")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("USER_NOT_FOUND"));
    }

    @Test
    void updateStatus_ownAccount_is422() throws Exception {
        updateStatus(admin.getId(), "DISABLED")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("CANNOT_CHANGE_OWN_STATUS"));
    }

    @Test
    void updateStatus_canReactivateALockedAccount() throws Exception {
        Student student = data.studentWithAccount("UM0003", "um-relock");
        updateStatus(student.getUserId(), "LOCKED").andExpect(status().isOk());
        updateStatus(student.getUserId(), "ACTIVE").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.studentId").value(student.getId()));

        mvc.perform(get("/api/v1/auth/me").with(httpBasic("um-relock", TestData.PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void updateStatus_invalidValue_is400() throws Exception {
        updateStatus(admin.getId() + 1, "BANNED").andExpect(status().isBadRequest());
    }

    private ResultActions createUser(String json) throws Exception {
        return mvc.perform(post("/api/v1/users").with(httpBasic("um-admin", TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions updateStatus(Long id, String status) throws Exception {
        return mvc.perform(patch("/api/v1/users/{id}/status", id).with(httpBasic("um-admin", TestData.PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + status + "\"}"));
    }
}
