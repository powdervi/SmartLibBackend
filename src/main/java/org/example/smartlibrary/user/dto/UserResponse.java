package org.example.smartlibrary.user.dto;

import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;

import java.time.Instant;

public record UserResponse(
        Long id,
        String username,
        UserRole role,
        UserStatus status,
        Long studentId,
        Instant lastLoginAt,
        Instant createdAt
) {
}
