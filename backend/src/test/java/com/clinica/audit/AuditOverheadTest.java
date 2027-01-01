package com.clinica.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.clinica.service.audit.AuditService;
import com.clinica.support.Evidence;
import com.clinica.support.EvidenceExtension;
import com.clinica.support.IntegrationTestBase;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * docs/SECURITY_SPEC.md 12, "overhead of audit writes per request": the same request with the audit write on and off,
 * in pairs whose order is random so that warm-up and background load fall on both sides equally. Times are for the
 * whole request inside the server (security filters, service, SQL, commit), without the network to the browser.
 * The switch exists only in this test; the application has no way to turn auditing off.
 */
class AuditOverheadTest extends IntegrationTestBase {

    private static final int WARM_UP = 100;
    private static final int PAIRS = 300;

    @MockitoSpyBean AuditService audit;
    private volatile boolean auditOn = true;

    private interface Request {
        int send(int i) throws Exception;
    }

    @BeforeEach
    void makeAuditingSwitchable() {
        doAnswer(call -> auditOn ? call.callRealMethod() : null).when(audit).record(any(), any(), any(), any(), any(), any());
    }

    @AfterEach
    void restoreAuditing() {
        auditOn = true;
        reset(audit);
    }

    @Test
    @Evidence(input = "300 pairs of GET /api/patients/{id}, audit write on and off in random order, after 100 warm-up requests",
            expected = "One audit row per audited request and none for the others; median and p95 reported")
    void readOverhead() throws Exception {
        measure("read (GET /api/patients/{id} as doctor)", "PATIENT_RECORD_VIEWED",
                i -> status(get(docA, "/api/patients/" + patient1.getId())));
    }

    @Test
    @Evidence(input = "300 pairs of PUT /api/patients/{id}, audit write on and off in random order, after 100 warm-up requests",
            expected = "One audit row per audited request and none for the others; median and p95 reported")
    void changeOverhead() throws Exception {
        measure("change (PUT /api/patients/{id} as receptionist)", "PATIENT_UPDATED",
                i -> status(call(rita, HttpMethod.PUT, "/api/patients/" + patient1.getId(),
                        "{\"name\":\"Pia Garcia\",\"age\":30,\"contact\":\"0918%07d\",\"ailment\":\"cough\"}".formatted(i))));
    }

    private void measure(String name, String action, Request request) throws Exception {
        int n = 0;
        for (int i = 0; i < WARM_UP; i++) {
            auditOn = i % 2 == 0;
            assertThat(request.send(++n)).isEqualTo(200);
        }
        double[] on = new double[PAIRS];
        double[] off = new double[PAIRS];
        double[] added = new double[PAIRS];
        Random order = new Random(42);
        long rowsBefore = auditCount(action);
        for (int i = 0; i < PAIRS; i++) {
            boolean onFirst = order.nextBoolean();
            for (boolean audited : new boolean[]{onFirst, !onFirst}) {
                auditOn = audited;
                long start = System.nanoTime();
                int status = request.send(++n);
                double millis = (System.nanoTime() - start) / 1e6;
                assertThat(status).isEqualTo(200);
                (audited ? on : off)[i] = millis;
            }
            added[i] = on[i] - off[i];
        }
        assertThat(auditCount(action) - rowsBefore).as("one audit row per audited request, none for the others").isEqualTo(PAIRS);

        String report = String.format(Locale.ROOT, "%s, %d pairs after %d warm-up requests; "
                        + "audit on: median %.2f ms, p95 %.2f ms; audit off: median %.2f ms, p95 %.2f ms; "
                        + "added per request (on minus off, paired): median %.2f ms, p95 %.2f ms; machine: %s, %d logical CPUs, %s, MySQL %s",
                name, PAIRS, WARM_UP, percentile(on, 50), percentile(on, 95), percentile(off, 50), percentile(off, 95),
                percentile(added, 50), percentile(added, 95), System.getenv().getOrDefault("PROCESSOR_IDENTIFIER", System.getProperty("os.arch")),
                Runtime.getRuntime().availableProcessors(), System.getProperty("os.name"),
                jdbc.queryForObject("SELECT VERSION()", String.class));
        System.out.println("AUDIT OVERHEAD: " + report);
        EvidenceExtension.observed(report);
    }

    /** Nearest-rank percentile, as in the login latency measurement. */
    private static double percentile(double[] values, int p) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[(int) Math.ceil(sorted.length * p / 100.0) - 1];
    }
}
