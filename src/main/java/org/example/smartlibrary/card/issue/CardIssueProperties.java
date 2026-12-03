package org.example.smartlibrary.card.issue;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param pukReplayWindow how long the generated PUK stays in memory (never in MySQL) so that a retried request with
 *                        the same idempotency key, by the same ADMIN, can receive it again after a lost HTTP
 *                        response. {@code 0} disables re-delivery: the PUK is then returned exactly once.
 * @param maxValidityYears the latest allowed {@code expiresOn}, in years from today
 */
@ConfigurationProperties(prefix = "app.card.issue")
public record CardIssueProperties(Duration pukReplayWindow, Integer maxValidityYears) {

    public CardIssueProperties {
        pukReplayWindow = pukReplayWindow == null ? Duration.ofMinutes(10) : pukReplayWindow;
        maxValidityYears = maxValidityYears == null ? 10 : maxValidityYears;
    }
}
