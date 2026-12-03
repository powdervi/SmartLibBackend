package org.example.smartlibrary.card.issue;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.common.api.ApiResponse;
import org.example.smartlibrary.security.AppUserPrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Card issuance (Master Spec §6.5 / §9.3), ADMIN only. M2 DRAFT contract: docs/contracts/REST_API_CONTRACT_M2_DRAFT.md.
 * Responses may contain the PUK, so they are never cacheable.
 */
@RestController
@RequestMapping("/api/v1/cards")
@RequiredArgsConstructor
public class CardIssueController {

    private final CardIssueService cardIssueService;

    /** 201 on a new issue, 200 when the idempotency key replays an already successful one. */
    @PostMapping("/issue")
    public ResponseEntity<ApiResponse<IssueCardResponse>> issue(@Valid @RequestBody IssueCardRequest request,
                                                                @AuthenticationPrincipal AppUserPrincipal principal) {
        IssueCardResponse response = cardIssueService.issue(request, principal.getId(), principal.getUsername());
        return ResponseEntity.status(response.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.of(response));
    }

    /** Settles an UNKNOWN issue from GET_STATUS; never resends ISSUE_CARD. */
    @PostMapping("/operations/{operationId}/reconcile")
    public ResponseEntity<ApiResponse<IssueCardResponse>> reconcile(@PathVariable long operationId,
                                                                    @Valid @RequestBody ReconcileIssueRequest request,
                                                                    @AuthenticationPrincipal AppUserPrincipal principal) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.of(cardIssueService.reconcile(operationId, request, principal.getId(),
                        principal.getUsername())));
    }
}
