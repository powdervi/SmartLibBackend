package org.example.smartlibrary.user.dto;

import jakarta.validation.constraints.NotNull;
import org.example.smartlibrary.user.entity.UserStatus;

public record UpdateUserStatusRequest(@NotNull UserStatus status) {
}
