package org.example.smartlibrary;

import org.example.smartlibrary.support.TestSchemaInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** Context starts and every entity validates against the real MySQL schema (ddl-auto=validate). */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestSchemaInitializer.class)
class SmartLibraryApplicationTests {

    @Test
    void contextLoads() {
    }
}
