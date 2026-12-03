package org.example.smartlibrary.card.controller;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.card.dto.CardOperationResponse;
import org.example.smartlibrary.card.dto.CardResponse;
import org.example.smartlibrary.card.dto.CardSearchCriteria;
import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.service.CardQueryService;
import org.example.smartlibrary.common.api.ApiResponse;
import org.example.smartlibrary.security.AppUserPrincipal;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read-only card metadata. Issuing and every other chip operation will go through the CardGateway. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class CardController {

    private final CardQueryService cardQueryService;

    /** ADMIN only. */
    @GetMapping("/cards")
    public ApiResponse<List<CardResponse>> search(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) String cardUid,
            @RequestParam(required = false) CardIssuanceStatus issuanceStatus,
            @RequestParam(required = false) CardManagementStatus managementStatus,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.of(cardQueryService.search(
                new CardSearchCriteria(studentId, cardUid, issuanceStatus, managementStatus), pageable));
    }

    @GetMapping("/cards/{id}")
    public ApiResponse<CardResponse> get(@PathVariable Long id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return ApiResponse.of(cardQueryService.get(id, principal.toCurrentUser()));
    }

    @GetMapping("/students/{studentId}/cards")
    public ApiResponse<List<CardResponse>> listByStudent(@PathVariable Long studentId,
                                                         @AuthenticationPrincipal AppUserPrincipal principal) {
        return ApiResponse.of(cardQueryService.listByStudent(studentId, principal.toCurrentUser()));
    }

    @GetMapping("/cards/{id}/operations")
    public ApiResponse<List<CardOperationResponse>> listOperations(
            @PathVariable Long id,
            @AuthenticationPrincipal AppUserPrincipal principal,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.of(cardQueryService.listOperations(id, principal.toCurrentUser(), pageable));
    }
}
