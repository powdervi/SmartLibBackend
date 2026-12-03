package org.example.smartlibrary.cardgateway.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.cardgateway.dto.CardSessionResponse;
import org.example.smartlibrary.cardgateway.dto.ChipStatusResponse;
import org.example.smartlibrary.cardgateway.dto.OpenCardSessionRequest;
import org.example.smartlibrary.cardgateway.dto.VirtualReaderResponse;
import org.example.smartlibrary.cardgateway.service.CardSessionService;
import org.example.smartlibrary.common.api.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Card Reader before PIN (Master Spec §5.3 / §9.2). ADMIN only, and a session is usable only by the ADMIN who
 * opened it (another caller gets 404 CARD_SESSION_NOT_FOUND). No raw APDU endpoint is exposed.
 * Every chip value returned was read from the card in this request; nothing is synthesised from MySQL.
 */
@RestController
@RequiredArgsConstructor
public class CardSessionController {

    private final CardSessionService cardSessionService;

    @GetMapping("/api/v1/virtual-readers")
    public ApiResponse<List<VirtualReaderResponse>> readers() {
        return ApiResponse.of(cardSessionService.readers());
    }

    @PostMapping("/api/v1/card-sessions")
    public ResponseEntity<ApiResponse<CardSessionResponse>> open(
            @Valid @RequestBody(required = false) OpenCardSessionRequest request,
            @AuthenticationPrincipal UserDetails principal) {
        OpenCardSessionRequest body = request == null ? new OpenCardSessionRequest(null, null) : request;
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.of(cardSessionService.open(body, principal.getUsername())));
    }

    @GetMapping("/api/v1/card-sessions/{sessionId}/status")
    public ApiResponse<ChipStatusResponse> status(@PathVariable String sessionId,
                                                @AuthenticationPrincipal UserDetails principal) {
        return ApiResponse.of(cardSessionService.status(sessionId, principal.getUsername()));
    }

    @DeleteMapping("/api/v1/card-sessions/{sessionId}")
    public ResponseEntity<Void> close(@PathVariable String sessionId,
                                      @AuthenticationPrincipal UserDetails principal) {
        cardSessionService.close(sessionId, principal.getUsername());
        return ResponseEntity.noContent().build();
    }
}
