package com.clinica.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Runs the timed jobs (deleting expired drafts). */
@Configuration
@EnableScheduling
@ConditionalOnBooleanProperty("clinica.scheduling.enabled")
public class SchedulingConfig {
}
