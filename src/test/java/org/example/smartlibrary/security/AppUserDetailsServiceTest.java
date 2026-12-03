package org.example.smartlibrary.security;

import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;
import org.example.smartlibrary.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.smartlibrary.support.Entities.withId;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppUserDetailsServiceTest {

    @Mock
    private UserRepository userRepository;
    @InjectMocks
    private AppUserDetailsService service;

    @Test
    void loadsPrincipalWithRoleAuthority() {
        User user = withId(User.create("admin", "$2a$hash", UserRole.ADMIN), 1L);
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(user));

        AppUserPrincipal principal = (AppUserPrincipal) service.loadUserByUsername("admin");

        assertThat(principal.getId()).isEqualTo(1L);
        assertThat(principal.getPassword()).isEqualTo("$2a$hash");
        assertThat(principal.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_ADMIN");
        assertThat(principal.toCurrentUser().isAdmin()).isTrue();
    }

    @Test
    void unknownUsername_throwsUsernameNotFound() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadUserByUsername("ghost")).isInstanceOf(UsernameNotFoundException.class);
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,true,true", "LOCKED,false,true", "DISABLED,true,false"})
    void accountStatusMapsToSpringSecurityFlags(UserStatus status, boolean nonLocked, boolean enabled) {
        User user = withId(User.create("s", "h", UserRole.STUDENT), 2L);
        user.changeStatus(status);
        when(userRepository.findByUsername("s")).thenReturn(Optional.of(user));

        AppUserPrincipal principal = (AppUserPrincipal) service.loadUserByUsername("s");

        assertThat(principal.isAccountNonLocked()).isEqualTo(nonLocked);
        assertThat(principal.isEnabled()).isEqualTo(enabled);
    }

    @Test
    void eraseCredentials_removesHash_andToStringNeverContainsIt() {
        AppUserPrincipal principal = AppUserPrincipal.from(withId(User.create("s", "$2a$secret-hash", UserRole.STUDENT), 3L));

        assertThat(principal.toString()).doesNotContain("secret-hash");
        principal.eraseCredentials();
        assertThat(principal.getPassword()).isNull();
    }
}
