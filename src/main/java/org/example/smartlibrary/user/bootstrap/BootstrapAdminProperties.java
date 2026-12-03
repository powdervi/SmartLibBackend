package org.example.smartlibrary.user.bootstrap;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.bootstrap.admin")
public record BootstrapAdminProperties(boolean enabled, String username, String password) {

    @Override
    public String toString() {
        return "BootstrapAdminProperties[enabled=" + enabled + ", username=" + username + "]";
    }
}
