package com.clinica.config;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

/** The clinic's wall clock (visits are stored in local time), read from the injectable Clock so tests can move it. */
@Component
public class ClinicTime {

    private static final ZoneId ZONE = ZoneId.of("Asia/Manila");

    private final Clock clock;

    public ClinicTime(Clock clock) {
        this.clock = clock;
    }

    /** Server time in UTC, at the precision the database keeps. */
    public Instant instant() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    public LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZONE);
    }

    public LocalDate today() {
        return now().toLocalDate();
    }
}
