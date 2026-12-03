package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.cardgateway.codec.IssuePolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/**
 * Server-side settings of ISSUE_CARD (M2-D6, M2-D7).
 *
 * @param maxValidityYears latest allowed {@code expiresOn}, in years from today
 * @param zone             calendar used for "today" when checking {@code expiresOn} and the date of birth
 * @param policy           borrowing policy written on every new card; defaults to APDU Contract 3.1
 *                         ({@code 05 0E 07D0 0000C350}). Invalid values fail application startup.
 */
@ConfigurationProperties(prefix = "app.card.issue")
public record CardIssueProperties(Integer maxValidityYears, ZoneId zone, Policy policy) {

    public CardIssueProperties {
        maxValidityYears = maxValidityYears == null ? 10 : maxValidityYears;
        zone = zone == null ? ZoneId.of("Asia/Ho_Chi_Minh") : zone;
        policy = policy == null ? new Policy(null, null, null, null) : policy;
        policy.toIssuePolicy();   // range check at startup
    }

    public record Policy(Integer maxBooks, Integer loanDays, Integer finePerDayVnd, Long debtThresholdVnd) {

        public IssuePolicy toIssuePolicy() {
            IssuePolicy d = IssuePolicy.DEFAULT;
            return new IssuePolicy(
                    maxBooks == null ? d.maxBooks() : maxBooks,
                    loanDays == null ? d.loanDays() : loanDays,
                    finePerDayVnd == null ? d.finePerDayVnd() : finePerDayVnd,
                    debtThresholdVnd == null ? d.debtThresholdVnd() : debtThresholdVnd);
        }
    }
}
