package com.clinica.support;

import com.clinica.database.DatabaseUpdate;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Updates the test database as its owner before the application under test starts, as the real command does. */
public class UpdatedTestDatabase implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Environment settings = context.getEnvironment();
        DatabaseUpdate.apply(new DriverManagerDataSource(settings.getRequiredProperty("spring.datasource.url"),
                settings.getRequiredProperty("spring.sql.init.username"), settings.getRequiredProperty("spring.sql.init.password")),
                settings.getRequiredProperty("clinica.database.grants"));
    }
}
