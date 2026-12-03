package org.example.smartlibrary.security;

import lombok.Getter;
import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * Immutable per-request snapshot of a {@link User}. A new instance is built on every request
 * (HTTP Basic re-authenticates each call), so no mutable state is shared between requests.
 */
@Getter
public final class AppUserPrincipal implements UserDetails, CredentialsContainer {

    private final Long id;
    private final String username;
    private final UserRole role;
    private final UserStatus status;
    private final List<GrantedAuthority> authorities;
    private String passwordHash;

    private AppUserPrincipal(User user) {
        this.id = user.getId();
        this.username = user.getUsername();
        this.passwordHash = user.getPasswordHash();
        this.role = user.getRole();
        this.status = user.getStatus();
        this.authorities = List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
    }

    public static AppUserPrincipal from(User user) {
        return new AppUserPrincipal(user);
    }

    public CurrentUser toCurrentUser() {
        return new CurrentUser(id, role);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public boolean isAccountNonLocked() {
        return status != UserStatus.LOCKED;
    }

    @Override
    public boolean isEnabled() {
        return status != UserStatus.DISABLED;
    }

    /** Called by ProviderManager after authentication so the hash does not linger in the SecurityContext. */
    @Override
    public void eraseCredentials() {
        this.passwordHash = null;
    }

    @Override
    public String toString() {
        return "AppUserPrincipal[id=" + id + ", username=" + username + ", role=" + role + ", status=" + status + "]";
    }
}
