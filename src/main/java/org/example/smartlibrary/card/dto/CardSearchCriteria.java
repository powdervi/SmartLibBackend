package org.example.smartlibrary.card.dto;

import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;

public record CardSearchCriteria(Long studentId, String cardUid,
                                 CardIssuanceStatus issuanceStatus, CardManagementStatus managementStatus) {
}
