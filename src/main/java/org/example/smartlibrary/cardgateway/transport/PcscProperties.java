package org.example.smartlibrary.cardgateway.transport;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param enabled            off by default so the app (and tests) start without a reader
 * @param readerName         exact PC/SC reader name, e.g. "JAVACOS Virtual Contact Reader 0" (JCIDE)
 * @param commandTimeout     max wait for one APDU response; exceeding it makes the outcome unknown
 * @param readerLockTimeout  max wait for another request to release the reader
 */
@ConfigurationProperties(prefix = "app.card.pcsc")
public record PcscProperties(boolean enabled, String readerName, Duration commandTimeout, Duration readerLockTimeout) {

    public PcscProperties {
        commandTimeout = commandTimeout == null ? Duration.ofSeconds(10) : commandTimeout;
        readerLockTimeout = readerLockTimeout == null ? Duration.ofSeconds(5) : readerLockTimeout;
    }
}
