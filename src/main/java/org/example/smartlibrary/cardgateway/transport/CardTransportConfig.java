package org.example.smartlibrary.cardgateway.transport;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.smartcardio.TerminalFactory;

@Configuration
@EnableConfigurationProperties(PcscProperties.class)
public class CardTransportConfig {

    @Bean
    public ApduTransport apduTransport(PcscProperties properties) {
        if (!properties.enabled()) {
            return new DisabledApduTransport();
        }
        if (properties.readerName() == null || properties.readerName().isBlank()) {
            throw new IllegalStateException("app.card.pcsc.reader-name must be set when the PC/SC transport is enabled");
        }
        return new PcscApduTransport(properties, TerminalFactory.getDefault());
    }
}
