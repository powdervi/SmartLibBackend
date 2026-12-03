package org.example.smartlibrary.auth.controller;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.auth.dto.CurrentAccountResponse;
import org.example.smartlibrary.auth.service.AuthService;
import org.example.smartlibrary.common.api.ApiResponse;
import org.example.smartlibrary.security.AppUserPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login = {@code GET /api/v1/auth/me} with HTTP Basic credentials. There is no login/logout
 * endpoint: authentication is stateless, so "logout" is the app discarding the stored credentials.
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @GetMapping("/me")
    public ApiResponse<CurrentAccountResponse> me(@AuthenticationPrincipal AppUserPrincipal principal) {
        return ApiResponse.of(authService.currentAccount(principal));
    }
}
