package org.example.smartlibrary.student.dto;

import java.time.Instant;
import java.time.LocalDate;

public record StudentResponse(
        Long id,
        String studentCode,
        String fullName,
        LocalDate dateOfBirth,
        String classDepartment,
        String avatarUrl,
        Long userId,
        Instant createdAt,
        Instant updatedAt
) {
}
