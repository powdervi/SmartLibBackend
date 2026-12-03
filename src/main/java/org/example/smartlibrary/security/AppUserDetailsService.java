package org.example.smartlibrary.security;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.user.repository.UserRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads the account from MySQL on every request, so a status change (LOCKED/DISABLED) by an
 * administrator takes effect on the caller's very next request.
 */
@Service
@RequiredArgsConstructor
public class AppUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        return userRepository.findByUsername(username)
                .map(AppUserPrincipal::from)
                // Message never reaches the client: DaoAuthenticationProvider converts it to BadCredentialsException.
                .orElseThrow(() -> new UsernameNotFoundException("Unknown user"));
    }
}
