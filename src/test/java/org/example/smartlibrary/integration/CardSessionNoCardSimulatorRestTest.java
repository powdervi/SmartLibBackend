package org.example.smartlibrary.integration;

import org.example.smartlibrary.support.SimulatorRestSupport;
import org.example.smartlibrary.support.TestSchemaInitializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import static org.example.smartlibrary.integration.CardSessionSimulatorRestTest.assertError;

/**
 * REAL PC/SC, REAL REST, empty reader: the backend is pointed at "JAVACOS Virtual Contactless Reader 1", a real
 * JCIDE reader that holds no card (JCIDE exports its card on the contact reader). Shows CARD_NOT_PRESENT coming
 * from the real driver, and that a failed connect does not leave the reader locked (second attempt is not BUSY).
 */
@EnabledIfEnvironmentVariable(named = "SMARTLIB_PCSC_IT", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.card.pcsc.enabled=true",
        "app.card.pcsc.reader-name=JAVACOS Virtual Contactless Reader 1",
        "app.card.pcsc.reader-lock-timeout=2s"
})
@ActiveProfiles("test")
@Import(TestSchemaInitializer.class)
class CardSessionNoCardSimulatorRestTest extends SimulatorRestSupport {

    @Test
    void emptyReader_isCardNotPresent_andTheReaderIsNotLeftLocked() throws Exception {
        assertError(call("POST", "/api/v1/card-sessions", admin, null), 409, "CARD_NOT_PRESENT");
        assertError(call("POST", "/api/v1/card-sessions", admin, null), 409, "CARD_NOT_PRESENT");
    }
}
