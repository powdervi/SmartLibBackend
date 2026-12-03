package org.example.smartlibrary.support;

import org.springframework.boot.jdbc.init.DataSourceScriptDatabaseInitializer;
import org.springframework.boot.sql.init.DatabaseInitializationMode;
import org.springframework.boot.sql.init.DatabaseInitializationSettings;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;

/**
 * Creates the test schema from the production DDL script the first time tests run, so tests exercise
 * the real MySQL constraints (CHECKs, generated columns, unique keys) instead of a Hibernate-generated
 * approximation. Registered as a database initializer, so JPA (with ddl-auto=validate) starts after it.
 *
 * <p>Refuses to touch any schema whose name does not end in "_test".
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestSchemaInitializer {

    @Bean
    DataSourceScriptDatabaseInitializer testSchemaScriptInitializer(DataSource dataSource) {
        DatabaseInitializationSettings settings = new DatabaseInitializationSettings();
        settings.setSchemaLocations(List.of("classpath:smart_library_full.sql"));
        settings.setMode(DatabaseInitializationMode.ALWAYS);
        return new DataSourceScriptDatabaseInitializer(dataSource, settings) {
            @Override
            public boolean initializeDatabase() {
                JdbcTemplate jdbc = new JdbcTemplate(dataSource);
                String schema = jdbc.queryForObject("SELECT DATABASE()", String.class);
                if (schema == null || !schema.endsWith("_test")) {
                    throw new IllegalStateException("Refusing to initialize non-test schema: " + schema);
                }
                Integer tables = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'users'",
                        Integer.class);
                return tables != null && tables == 0 && super.initializeDatabase();
            }
        };
    }
}
