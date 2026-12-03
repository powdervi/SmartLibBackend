package org.example.smartlibrary.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.exception.ErrorCode;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 401 responses. Distinguishes "no credentials" from "bad credentials" and, only after the
 * password has been verified (see SecurityConfig), "account locked/disabled".
 * Unknown username and wrong password produce the same INVALID_CREDENTIALS response.
 */
@Component
@RequiredArgsConstructor
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    static final String REALM = "SmartLibrary";

    private final SecurityErrorWriter errorWriter;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"" + REALM + "\"");
        errorWriter.write(response, toErrorCode(ex));
    }

    private static ErrorCode toErrorCode(AuthenticationException ex) {
        if (ex instanceof LockedException) {
            return ErrorCode.ACCOUNT_LOCKED;
        }
        if (ex instanceof DisabledException) {
            return ErrorCode.ACCOUNT_DISABLED;
        }
        if (ex instanceof InsufficientAuthenticationException) {
            return ErrorCode.AUTHENTICATION_REQUIRED;
        }
        return ErrorCode.INVALID_CREDENTIALS;
    }
}
