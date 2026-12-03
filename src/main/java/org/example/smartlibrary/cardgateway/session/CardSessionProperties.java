package org.example.smartlibrary.cardgateway.session;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param idleTimeout a card session not used for this long is closed (card reset, PIN session ends)
 *                    so a forgotten session cannot hold the reader forever
 */
@ConfigurationProperties(prefix = "app.card.session")
public record CardSessionProperties(Duration idleTimeout) {

    public CardSessionProperties {
        idleTimeout = idleTimeout == null ? Duration.ofMinutes(2) : idleTimeout;
    }
}
