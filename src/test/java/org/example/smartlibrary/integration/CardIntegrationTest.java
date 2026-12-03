package org.example.smartlibrary.integration;

import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.support.IntegrationTest;
import org.example.smartlibrary.support.TestData;
import org.example.smartlibrary.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class CardIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TestData data;

    private User admin;
    private Student owner;
    private Student other;
    private long ownCurrentCard;
    private long ownOldCard;
    private long otherCard;

    @BeforeEach
    void setUp() {
        admin = data.admin("cd-admin");
        owner = data.studentWithAccount("CD0001", "cd-owner");
        other = data.studentWithAccount("CD0002", "cd-other");
        ownOldCard = data.card(owner.getId(), "A000000000000001", "ISSUED", "REPLACED");
        ownCurrentCard = data.card(owner.getId(), "A000000000000002", "ISSUED", "ACTIVE");
        otherCard = data.card(other.getId(), "B000000000000001", "PENDING", "ACTIVE");
        data.operation(ownCurrentCard, admin.getId(), "cd-op-1", "ISSUE_CARD", "SUCCEEDED");
        data.operation(ownCurrentCard, admin.getId(), "cd-op-2", "CHANGE_PIN", "UNKNOWN");
    }

    @Test
    void adminListsAndFiltersCards() throws Exception {
        mvc.perform(get("/api/v1/cards").with(as("cd-admin")).param("studentId", String.valueOf(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2));

        mvc.perform(get("/api/v1/cards").with(as("cd-admin")).param("cardUid", "a000000000000002"))
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].current").value(true))
                .andExpect(jsonPath("$.data[0].synced.balanceVnd").value(50000))
                .andExpect(jsonPath("$.data[0].synced.pinTriesLeft").value(3));

        mvc.perform(get("/api/v1/cards").with(as("cd-admin")).param("managementStatus", "REPLACED")
                        .param("studentId", String.valueOf(owner.getId())))
                .andExpect(jsonPath("$.data[0].id").value(ownOldCard))
                .andExpect(jsonPath("$.data[0].current").value(false));
    }

    @Test
    void studentCannotListAllCards() throws Exception {
        mvc.perform(get("/api/v1/cards").with(as("cd-owner"))).andExpect(status().isForbidden());
    }

    @Test
    void studentReadsOwnCard_butNotAnotherStudentsCard() throws Exception {
        mvc.perform(get("/api/v1/cards/{id}", ownCurrentCard).with(as("cd-owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cardUid").value("A000000000000002"));

        mvc.perform(get("/api/v1/cards/{id}", otherCard).with(as("cd-owner")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
    }

    @Test
    void unknownCard_is404() throws Exception {
        mvc.perform(get("/api/v1/cards/987654321").with(as("cd-admin")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CARD_NOT_FOUND"));
    }

    @Test
    void studentCardHistory_ownershipEnforced() throws Exception {
        mvc.perform(get("/api/v1/students/{id}/cards", owner.getId()).with(as("cd-owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));

        mvc.perform(get("/api/v1/students/{id}/cards", other.getId()).with(as("cd-owner")))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/students/{id}/cards", other.getId()).with(as("cd-admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        mvc.perform(get("/api/v1/students/987654321/cards").with(as("cd-admin")))
                .andExpect(status().isNotFound());
    }

    @Test
    void operationJournal_pagedAndOwnershipEnforced() throws Exception {
        mvc.perform(get("/api/v1/cards/{id}/operations", ownCurrentCard).with(as("cd-owner")).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].idempotencyKey").doesNotExist());

        mvc.perform(get("/api/v1/cards/{id}/operations", otherCard).with(as("cd-owner")))
                .andExpect(status().isForbidden());
    }

    @Test
    void cardsAreReadOnly_noIssueEndpointExists() throws Exception {
        mvc.perform(post("/api/v1/cards").with(as("cd-admin")))
                .andExpect(status().isForbidden());
    }

    private static RequestPostProcessor as(String username) {
        return httpBasic(username, TestData.PASSWORD);
    }
}
