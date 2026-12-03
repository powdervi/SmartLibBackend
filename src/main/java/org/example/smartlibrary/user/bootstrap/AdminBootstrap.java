package org.example.smartlibrary.user.bootstrap;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.user.dto.CreateUserRequest;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.service.UserService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Creates the first ADMIN from environment variables, because the users API itself requires an
 * ADMIN. Off by default; does nothing if any ADMIN already exists. No credentials live in source.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(BootstrapAdminProperties.class)
@ConditionalOnProperty(prefix = "app.bootstrap.admin", name = "enabled", havingValue = "true")
public class AdminBootstrap implements ApplicationRunner {

    private final BootstrapAdminProperties properties;
    private final UserService userService;

    @Override
    public void run(ApplicationArguments args) {
        if (userService.adminExists()) {
            log.info("Admin bootstrap skipped: an ADMIN account already exists. Disable SMARTLIB_BOOTSTRAP_ADMIN.");
            return;
        }
        if (!StringUtils.hasText(properties.username()) || !StringUtils.hasText(properties.password())) {
            throw new IllegalStateException("Admin bootstrap enabled but SMARTLIB_ADMIN_USERNAME/SMARTLIB_ADMIN_PASSWORD are not set");
        }
        userService.createUser(new CreateUserRequest(properties.username(), properties.password(), UserRole.ADMIN, null));
        log.warn("Bootstrap ADMIN '{}' created. Disable SMARTLIB_BOOTSTRAP_ADMIN and remove the password variable now.",
                properties.username());
    }
}
