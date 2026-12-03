package org.example.smartlibrary.integration;

import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.support.IntegrationTest;
import org.example.smartlibrary.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.hasItems;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class StudentIntegrationTest {

    private static final String STUDENTS = "/api/v1/students";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TestData data;

    @BeforeEach
    void setUp() {
        data.admin("st-admin");
    }

    @Test
    void adminCreatesStudent_codeIsNormalized() throws Exception {
        createStudent("""
                {"studentCode":"st0001","fullName":"Nguyen Van A","dateOfBirth":"2003-04-05",
                 "classDepartment":"CNTT-K65","avatarUrl":"https://cdn.example.org/a.png"}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.studentCode").value("ST0001"))
                .andExpect(jsonPath("$.data.dateOfBirth").value("2003-04-05"))
                .andExpect(jsonPath("$.data.userId").doesNotExist());
    }

    @Test
    void duplicateStudentCode_is409() throws Exception {
        data.student("ST0002", "Existing");

        createStudent("""
                {"studentCode":"st0002","fullName":"Duplicate"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STUDENT_CODE_ALREADY_EXISTS"));
    }

    @Test
    void invalidStudent_is400WithFieldErrors() throws Exception {
        createStudent("""
                {"studentCode":"S-1","fullName":"  ","dateOfBirth":"2999-01-01","avatarUrl":"not a url"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[*].field")
                        .value(hasItems("studentCode", "fullName", "dateOfBirth", "avatarUrl")));
    }

    @Test
    void unknownStudent_is404() throws Exception {
        mvc.perform(get(STUDENTS + "/987654321").with(admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STUDENT_NOT_FOUND"));
    }

    @Test
    void nonNumericId_is400() throws Exception {
        mvc.perform(get(STUDENTS + "/abc").with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void patch_updatesOnlyProvidedFields_andIgnoresStudentCode() throws Exception {
        Student student = data.student("ST0003", "Before");

        mvc.perform(patch(STUDENTS + "/{id}", student.getId()).with(admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName":"After","studentCode":"HACKED"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName").value("After"))
                .andExpect(jsonPath("$.data.classDepartment").value("CNTT-K65"))
                .andExpect(jsonPath("$.data.studentCode").value("ST0003"));
    }

    @Test
    void search_filtersPagesAndSorts() throws Exception {
        data.student("ZQ0003", "Zq Charlie");
        data.student("ZQ0001", "Zq Alpha");
        data.student("ZQ0002", "Zq Bravo");
        data.studentWithAccount("ZQ0004", "zq-linked");

        mvc.perform(get(STUDENTS).with(admin())
                        .param("keyword", "zq").param("hasAccount", "false")
                        .param("sort", "fullName,asc").param("size", "2").param("page", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].fullName").value("Zq Alpha"))
                .andExpect(jsonPath("$.data[1].fullName").value("Zq Bravo"))
                .andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.page.totalPages").value(2));

        mvc.perform(get(STUDENTS).with(admin()).param("keyword", "ZQ00").param("hasAccount", "true"))
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].studentCode").value("ZQ0004"));
    }

    @Test
    void search_likeWildcardsInKeywordAreLiteral() throws Exception {
        data.student("WC0001", "Plain Name");

        mvc.perform(get(STUDENTS).with(admin()).param("keyword", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(0));
    }

    @Test
    void search_unknownSortProperty_is400() throws Exception {
        mvc.perform(get(STUDENTS).with(admin()).param("sort", "userId,desc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SORT"));
    }

    @Test
    void studentSeesOwnProfileOnly() throws Exception {
        Student own = data.studentWithAccount("ST0010", "st-own");
        Student other = data.student("ST0011", "Someone Else");

        mvc.perform(get(STUDENTS + "/me").with(httpBasic("st-own", TestData.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(own.getId()))
                .andExpect(jsonPath("$.data.studentCode").value("ST0010"));

        mvc.perform(get(STUDENTS + "/{id}", other.getId()).with(httpBasic("st-own", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
        mvc.perform(get(STUDENTS + "/{id}", own.getId()).with(httpBasic("st-own", TestData.PASSWORD)))
                .andExpect(status().isForbidden());
    }

    private ResultActions createStudent(String json) throws Exception {
        return mvc.perform(post(STUDENTS).with(admin()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
        return httpBasic("st-admin", TestData.PASSWORD);
    }
}
