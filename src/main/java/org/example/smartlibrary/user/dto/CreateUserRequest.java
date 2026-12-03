package org.example.smartlibrary.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.example.smartlibrary.user.entity.UserRole;

/**
 * @param studentId required when role = STUDENT: the existing, not-yet-linked student profile
 *                  this login account belongs to. Must be null for ADMIN.
 */
public record CreateUserRequest(
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9._-]{3,80}$",
                message = "must be 3-80 characters: letters, digits, '.', '_' or '-'")
        String username,

        @NotNull
        @Size(min = 8, max = 72, message = "must be between 8 and 72 characters")
        String password,

        @NotNull
        UserRole role,

        @Positive
        Long studentId
) {
    /** Keeps the raw password out of logs and exception messages. */
    @Override
    public String toString() {
        return "CreateUserRequest[username=" + username + ", role=" + role + ", studentId=" + studentId + "]";
    }
}
