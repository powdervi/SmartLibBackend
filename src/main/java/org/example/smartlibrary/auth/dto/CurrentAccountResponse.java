package org.example.smartlibrary.auth.dto;

import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;

/**
 * What the Android app needs after a successful login to pick the ADMIN or STUDENT flow.
 * {@code studentId} is null for ADMIN accounts.
 */
public record CurrentAccountResponse(Long id, String username, UserRole role, UserStatus status, Long studentId) {
}
