package com.clinica.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.config.ClinicTime;
import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.patient.Patient;
import com.clinica.service.access.CareLink;
import com.clinica.support.Evidence;
import com.clinica.support.EvidenceExtension;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Compares access ending 7, 30 and 90 days after a visit, on MADE-UP visits (docs/ACCESS_WINDOW_SIMULATION.md).
 * It asks the application's own rule, {@link CareLink#opensRecord}, and needs no database. The random seeds are fixed,
 * so every run gives the same numbers. Results go to target/access-window-simulation.csv.
 */
@ExtendWith(EvidenceExtension.class)
class AccessWindowSimulationTest {

    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");
    private static final int DAYS_BEFORE = 7;
    private static final int NO_LIMIT = 36_500;
    private static final int[] WINDOWS = {7, 30, 90, NO_LIMIT};
    private static final int RUNS = 10;

    // Assumptions, not clinic data.
    private static final int NEW_PATIENTS_PER_WEEKDAY = 5;
    private static final double CHANCE_OF_FOLLOW_UP = 0.6;
    private static final double CHANCE_CANCELLED = 0.1;
    private static final int DATE_SPREAD_DAYS = 7; // patients do not return on the exact day
    private static final LocalDate START = LocalDate.of(2024, 1, 1);
    private static final LocalDate MEASURE_FROM = START.plusYears(2); // two years to fill up
    private static final LocalDate END = START.plusYears(3);

    /** Days until the follow-up, and how common each is (percent). */
    private record Pattern(String name, int[] days, int[] percent) {
        int draw(Random random) {
            int roll = random.nextInt(100);
            for (int i = 0; i < days.length; i++) {
                roll -= percent[i];
                if (roll < 0) return days[i];
            }
            throw new IllegalStateException("percentages must add up to 100");
        }
    }

    private static final List<Pattern> PATTERNS = List.of(
            new Pattern("short", new int[]{7, 14, 28}, new int[]{35, 35, 30}),
            new Pattern("schwartz1999", new int[]{7, 28, 56, 84, 112, 182, 365}, new int[]{5, 15, 15, 25, 25, 10, 5}),
            new Pattern("welch1999", new int[]{30, 61, 91, 183, 365}, new int[]{10, 25, 30, 25, 10}));

    private record FollowUp(Appointment previous, LocalDate date, Appointment booked) {}

    private record World(List<Appointment> visits, List<FollowUp> followUps) {}

    private record Result(double openRecords, double blockedUnbooked, double blockedBooked) {}

    private static Appointment visit(Patient patient, LocalDate date, AppointmentStatus status) {
        Appointment visit = new Appointment();
        visit.setPatient(patient);
        visit.setAppointmentDate(date);
        visit.setStartTime(LocalTime.of(9, 0));
        visit.setStatus(status);
        return visit;
    }

    /** One doctor's visits over three years. */
    private static World world(Pattern pattern, long seed) {
        Random random = new Random(seed);
        List<Appointment> visits = new ArrayList<>();
        List<FollowUp> followUps = new ArrayList<>();
        for (LocalDate day = START; day.isBefore(END); day = day.plusDays(1)) {
            if (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) continue;
            for (int i = 0; i < NEW_PATIENTS_PER_WEEKDAY; i++) {
                Patient patient = new Patient();
                if (random.nextDouble() < CHANCE_CANCELLED) {
                    visits.add(visit(patient, day, AppointmentStatus.CANCELLED));
                    continue;
                }
                Appointment last = visit(patient, day, AppointmentStatus.COMPLETED);
                visits.add(last);
                while (random.nextDouble() < CHANCE_OF_FOLLOW_UP) {
                    int spread = random.nextInt(2 * DATE_SPREAD_DAYS + 1) - DATE_SPREAD_DAYS;
                    LocalDate date = last.getAppointmentDate().plusDays(Math.max(1, pattern.draw(random) + spread));
                    if (!date.isBefore(END)) break;
                    Appointment next = visit(patient, date, AppointmentStatus.COMPLETED);
                    followUps.add(new FollowUp(last, date, next));
                    visits.add(next);
                    last = next;
                }
            }
        }
        return new World(visits, followUps);
    }

    /** The application's access rule on a given day with a given setting. */
    private static CareLink ruleOn(LocalDate day, int daysAfter) {
        Clock noon = Clock.fixed(day.atTime(12, 0).atZone(MANILA).toInstant(), MANILA);
        return new CareLink(null, null, null, new ClinicTime(noon), DAYS_BEFORE, daysAfter);
    }

    private static Result measure(World world, int daysAfter) {
        double openRecords = 0;
        int days = 0;
        for (LocalDate day = MEASURE_FROM; day.isBefore(END); day = day.plusDays(7)) {
            CareLink rule = ruleOn(day, daysAfter);
            Set<Patient> open = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Appointment visit : world.visits) {
                if (rule.opensRecord(visit)) open.add(visit.getPatient());
            }
            openRecords += open.size();
            days++;
        }
        int total = 0;
        int blockedUnbooked = 0;
        int blockedBooked = 0;
        for (FollowUp followUp : world.followUps) {
            if (followUp.date.isBefore(MEASURE_FROM)) continue;
            total++;
            CareLink rule = ruleOn(followUp.date, daysAfter);
            if (!rule.opensRecord(followUp.previous)) {
                blockedUnbooked++;
                if (!rule.opensRecord(followUp.booked)) blockedBooked++;
            }
        }
        return new Result(openRecords / days, 100.0 * blockedUnbooked / total, 100.0 * blockedBooked / total);
    }

    private static String range(double[] values) {
        double min = Double.MAX_VALUE, max = 0, sum = 0;
        for (double v : values) {
            min = Math.min(min, v);
            max = Math.max(max, v);
            sum += v;
        }
        return String.format(Locale.ROOT, "%.1f,%.1f,%.1f", sum / values.length, min, max);
    }

    @Test
    @Evidence(input = "Made-up visits of one doctor over 3 years, 3 follow-up patterns, 10 runs each; access ending 7, 30, 90 days after a visit, or never",
            expected = "A longer window opens more records and blocks fewer unbooked follow-ups; a booked follow-up is never blocked")
    void compareSevenThirtyAndNinetyDays() throws Exception {
        StringBuilder csv = new StringBuilder("pattern,days_after,open_records_mean,open_min,open_max,"
                + "unbooked_followups_blocked_pct_mean,blocked_min,blocked_max,booked_followups_blocked_pct_max\n");
        for (Pattern pattern : PATTERNS) {
            List<World> worlds = new ArrayList<>();
            for (int run = 0; run < RUNS; run++) worlds.add(world(pattern, 20270101L + run));
            double[][] open = new double[WINDOWS.length][RUNS];
            double[][] blocked = new double[WINDOWS.length][RUNS];
            for (int w = 0; w < WINDOWS.length; w++) {
                double booked = 0;
                for (int run = 0; run < RUNS; run++) {
                    Result result = measure(worlds.get(run), WINDOWS[w]);
                    open[w][run] = result.openRecords;
                    blocked[w][run] = result.blockedUnbooked;
                    booked = Math.max(booked, result.blockedBooked);
                    if (w > 0) {
                        assertThat(open[w][run]).isGreaterThan(open[w - 1][run]);
                        assertThat(blocked[w][run]).isLessThanOrEqualTo(blocked[w - 1][run]);
                    }
                }
                assertThat(booked).isZero();
                csv.append(pattern.name).append(',').append(WINDOWS[w] == NO_LIMIT ? "none" : WINDOWS[w]).append(',')
                        .append(range(open[w])).append(',').append(range(blocked[w])).append(',').append(booked).append('\n');
            }
        }
        Path out = Path.of("target", "access-window-simulation.csv");
        Files.createDirectories(out.getParent());
        Files.writeString(out, csv);
        System.out.println("ACCESS WINDOW SIMULATION (made-up visits)\n" + csv);
    }
}
