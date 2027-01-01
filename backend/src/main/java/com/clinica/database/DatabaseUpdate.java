package com.clinica.database;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.sql.DataSource;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * Creates or updates the tables and the application account's rights, as the schema owner, then stops
 * (docs/DECISIONS.md F9). It is a command of its own so that the running application never needs the owner password:
 * {@code ./mvnw spring-boot:run "-Dspring-boot.run.arguments=update-database"}.
 * The scripts can be run again at any time. Settings: update-database.properties.
 */
public final class DatabaseUpdate {

    public static final String COMMAND = "update-database";

    private DatabaseUpdate() {
    }

    /** No beans and no scanning: this must not start any part of the application. */
    @Configuration(proxyBeanMethods = false)
    static class Settings {
    }

    /** Runs the command. Returns the process exit code. */
    public static int run(String... args) {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Settings.class)
                .web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF).logStartupInfo(false)
                .properties("spring.config.name=" + COMMAND).run(args)) {
            Environment settings = context.getEnvironment();
            String password = settings.getProperty("owner.password", "");
            if (password.isBlank()) {
                System.err.println("The database was not changed: CLINICA_OWNER_PASSWORD is not set. "
                        + "Put it in the .env file in the project's main folder, and run this command from the backend folder.");
                return 1;
            }
            String url = settings.getRequiredProperty("owner.url");
            apply(new DriverManagerDataSource(url, settings.getRequiredProperty("owner.username"), password),
                    settings.getRequiredProperty("owner.grants"));
            System.out.println("The database is up to date. You can start the application now.");
            return 0;
        } catch (RuntimeException failed) {
            Throwable cause = failed;
            while (cause.getCause() != null) cause = cause.getCause();
            System.err.println("The database update FAILED and may be half done. Fix the problem and run it again: " + cause.getMessage());
            return 1;
        }
    }

    /** Runs the scripts, then records which version of them this database has. */
    public static void apply(DataSource owner, String grants) {
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(owner);
        ResourceDatabasePopulator routines = new ResourceDatabasePopulator(new ClassPathResource("routines.sql"));
        routines.setSeparator("$$"); // the statements inside a routine already end with ;
        routines.execute(owner);
        new ResourceDatabasePopulator(new ClassPathResource(grants + ".sql")).execute(owner);
        new JdbcTemplate(owner).update("REPLACE INTO schema_version (id, fingerprint, updated_at) VALUES (1, ?, UTC_TIMESTAMP(3))",
                fingerprint(grants));
    }

    /** Identifies the exact scripts, so a changed script is noticed without anyone having to raise a version number. */
    static String fingerprint(String grants) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            for (String script : new String[]{"schema.sql", "routines.sql", grants + ".sql"}) {
                String text = new ClassPathResource(script).getContentAsString(StandardCharsets.UTF_8);
                sha256.update(text.replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8)); // Git may change line endings
            }
            return HexFormat.of().formatHex(sha256.digest());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
