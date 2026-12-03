package org.example.smartlibrary.auth.service;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.auth.dto.CurrentAccountResponse;
import org.example.smartlibrary.security.AppUserPrincipal;
import org.example.smartlibrary.student.service.StudentService;
import org.example.smartlibrary.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final StudentService studentService;
    private final Clock clock;

    /**
     * Account of the authenticated caller. The Android app calls this as its "login" request, so it
     * also records last_login_at (one UPDATE; other endpoints never write it, to avoid a write per request).
     */
    @Transactional
    public CurrentAccountResponse currentAccount(AppUserPrincipal principal) {
        userRepository.updateLastLoginAt(principal.getId(), Instant.now(clock));
        Long studentId = studentService.findStudentIdOfUser(principal.getId()).orElse(null);
        return new CurrentAccountResponse(principal.getId(), principal.getUsername(), principal.getRole(),
                principal.getStatus(), studentId);
    }
}
