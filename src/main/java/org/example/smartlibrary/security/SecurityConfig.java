package org.example.smartlibrary.security;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AccountStatusUserDetailsChecker;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Stateless HTTP Basic authentication for the Android client.
 *
 * <ul>
 *   <li>Every request carries {@code Authorization: Basic ...} and is authenticated against MySQL;
 *       no session or cookie is ever created, so a successful call grants nothing to later calls.</li>
 *   <li>CSRF is disabled: CSRF abuses credentials a browser attaches automatically (cookies). This API
 *       issues no cookies and Basic credentials are attached explicitly by the app.</li>
 *   <li>Authorization rules are declared here, in one place, and end with {@code denyAll()} so a new
 *       endpoint is closed until a rule is written for it. Per-record ownership is checked in services.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    private static final String ADMIN = "ADMIN";
    private static final String STUDENT = "STUDENT";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   AuthenticationManager authenticationManager,
                                                   RestAuthenticationEntryPoint entryPoint,
                                                   RestAccessDeniedHandler accessDeniedHandler) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authenticationManager(authenticationManager)
                .httpBasic(basic -> basic.authenticationEntryPoint(entryPoint))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").hasAnyRole(ADMIN, STUDENT)
                        .requestMatchers("/api/v1/users/**").hasRole(ADMIN)
                        .requestMatchers(HttpMethod.GET, "/api/v1/students/me").hasRole(STUDENT)
                        .requestMatchers(HttpMethod.GET, "/api/v1/students/*/cards").hasAnyRole(ADMIN, STUDENT)
                        .requestMatchers("/api/v1/students/**").hasRole(ADMIN)
                        .requestMatchers(HttpMethod.POST, "/api/v1/cards/issue",
                                "/api/v1/cards/operations/*/reconcile").hasRole(ADMIN)
                        .requestMatchers(HttpMethod.GET, "/api/v1/cards").hasRole(ADMIN)
                        .requestMatchers(HttpMethod.GET, "/api/v1/cards/**").hasAnyRole(ADMIN, STUDENT)
                        .requestMatchers(HttpMethod.GET, "/api/v1/virtual-readers").hasRole(ADMIN)
                        .requestMatchers("/api/v1/card-sessions", "/api/v1/card-sessions/**").hasRole(ADMIN)
                        .anyRequest().denyAll());
        return http.build();
    }

    /**
     * Account status is checked AFTER the password ({@code postAuthenticationChecks}) instead of the
     * default "before". Otherwise anyone could learn that a username exists and is locked without
     * knowing its password.
     */
    @Bean
    public AuthenticationManager authenticationManager(AppUserDetailsService userDetailsService,
                                                       PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        provider.setPreAuthenticationChecks(user -> { });
        provider.setPostAuthenticationChecks(new AccountStatusUserDetailsChecker());
        return new ProviderManager(provider);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
