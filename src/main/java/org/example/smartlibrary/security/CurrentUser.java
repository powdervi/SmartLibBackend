package org.example.smartlibrary.security;

import org.example.smartlibrary.user.entity.UserRole;

/**
 * The authenticated caller, as passed from controllers into services. Services use it for
 * ownership checks instead of reading the SecurityContext themselves, which keeps them testable
 * and makes the dependency on "who is calling" explicit.
 */
public record CurrentUser(Long userId, UserRole role) {

    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }
}
