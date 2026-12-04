package org.example.smartlibrary.cardgateway.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.cardgateway.dto.CardPhotoUploadResponse;
import org.example.smartlibrary.cardgateway.dto.UnblockCardRequest;
import org.example.smartlibrary.cardgateway.dto.UnblockCardResponse;
import org.example.smartlibrary.cardgateway.dto.UpdateCardProfileRequest;
import org.example.smartlibrary.cardgateway.dto.UpdateCardProfileResponse;
import org.example.smartlibrary.cardgateway.service.CardWriteService;
import org.example.smartlibrary.common.api.ApiResponse;
import org.example.smartlibrary.security.AppUserPrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * M3 card-session commands (REST contract M3): UNBLOCK, SET_INFO, SET_PHOTO, GET_PHOTO. ADMIN only (SecurityConfig
 * {@code /api/v1/card-sessions/**}), and only on a session the caller opened (else 404 CARD_SESSION_NOT_FOUND).
 * Write results come from the card's status words; nothing here is retried.
 */
@RestController
@RequiredArgsConstructor
public class CardWriteController {

    private final CardWriteService cardWriteService;

    /** UNBLOCK (2C): PUK + new PIN. The PIN session ends: verify-pin with the new PIN afterwards. */
    @PostMapping("/api/v1/card-sessions/{sessionId}/unblock")
    public ApiResponse<UnblockCardResponse> unblock(@PathVariable String sessionId,
                                                    @Valid @RequestBody UnblockCardRequest request,
                                                    @AuthenticationPrincipal AppUserPrincipal principal) {
        return ApiResponse.of(cardWriteService.unblock(sessionId, principal.getUsername(),
                principal.toCurrentUser().userId(), request.puk(), request.newPin()));
    }

    /** SET_INFO (31) after VERIFY_PIN: fullName / dateOfBirth / classDepartment, only those present change. */
    @PatchMapping("/api/v1/card-sessions/{sessionId}/profile")
    public ApiResponse<UpdateCardProfileResponse> updateProfile(@PathVariable String sessionId,
                                                                @RequestBody UpdateCardProfileRequest request,
                                                                @AuthenticationPrincipal AppUserPrincipal principal) {
        return ApiResponse.of(cardWriteService.updateProfile(sessionId, principal.getUsername(),
                principal.toCurrentUser().userId(), request));
    }

    /** SET_PHOTO (33) after VERIFY_PIN. Body: the raw JPEG ({@code Content-Type: image/jpeg}), 1..3072 bytes. */
    @PutMapping(path = "/api/v1/card-sessions/{sessionId}/photo", consumes = MediaType.IMAGE_JPEG_VALUE)
    public ApiResponse<CardPhotoUploadResponse> putPhoto(@PathVariable String sessionId, @RequestBody byte[] jpeg,
                                                         @AuthenticationPrincipal AppUserPrincipal principal) {
        return ApiResponse.of(cardWriteService.putPhoto(sessionId, principal.getUsername(),
                principal.toCurrentUser().userId(), jpeg));
    }

    /** GET_PHOTO (32) after VERIFY_PIN: the raw JPEG read from the chip now ({@code image/jpeg}); errors are JSON. */
    @GetMapping(path = "/api/v1/card-sessions/{sessionId}/photo")
    public ResponseEntity<byte[]> getPhoto(@PathVariable String sessionId,
                                           @AuthenticationPrincipal AppUserPrincipal principal) {
        CardWriteService.CardPhoto photo = cardWriteService.getPhoto(sessionId, principal.getUsername());
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .contentLength(photo.jpeg().length)
                .cacheControl(CacheControl.noStore())
                .header("X-Card-Uid", photo.cardUid())
                .header("X-Photo-Sha256", photo.sha256())
                .header("X-Photo-Source", "CHIP")
                .body(photo.jpeg());
    }
}
