package com.clinica.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.service.auth.TotpService;
import com.clinica.support.Evidence;
import com.clinica.support.EvidenceExtension;
import com.clinica.support.IntegrationTestBase;
import com.clinica.support.TestTotp;
import java.io.IOException;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * docs/SECURITY_SPEC.md 6 and 12 test 7: idle expiry on a real running server, over real HTTP. MockMvc cannot show
 * this, because the servlet container expires sessions. The timeout is the production property shortened from 15
 * minutes to 1, the shortest Tomcat accepts, so this test really waits for over a minute.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.servlet.session.timeout=1m")
class IdleTimeoutTest extends IntegrationTestBase {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Value("${local.server.port}") int port;

    /** One browser: its own cookies, and the CSRF header the frontend sends. */
    private final class Browser {
        private final CookieManager cookies = new CookieManager();
        private final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> get(String path) throws IOException, InterruptedException {
            return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, String body) throws IOException, InterruptedException {
            String csrf = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                    .map(HttpCookie::getValue).findFirst().orElseThrow();
            return http.send(request(path).header("X-XSRF-TOKEN", csrf).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        }

        Browser signIn(User user) throws IOException, InterruptedException {
            get("/api/auth/csrf");
            assertThat(post("/api/auth/login", "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(user.getUsername(), PASSWORD))
                    .statusCode()).isEqualTo(200);
            String code = TestTotp.code(TotpService.base32(SECRET), clock.instant(), 0);
            assertThat(post("/api/auth/mfa/verify", "{\"code\":\"" + code + "\"}").statusCode()).isEqualTo(200);
            return this;
        }
    }

    private int idleTimeoutRows(User user) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'SESSION_IDLE_TIMEOUT' AND outcome = 'SUCCESS' "
                + "AND actor_user_id = ?", Integer.class, user.getId());
    }

    @Test
    @Evidence(input = "Real server with the idle timeout set to 1 minute; one session left idle and one used every 16.5 s, both for 66 s",
            expected = "Idle session gets 401 and one SESSION_IDLE_TIMEOUT audit row; active session still gets 200 and has none")
    void anIdleSessionEndsAndAnActiveOneOutlivesTheTimeout() throws Exception {
        User idleUser = newEnrolledUser("idle1", Role.RECEPTIONIST, SECRET);
        User activeUser = newEnrolledUser("active1", Role.RECEPTIONIST, SECRET);
        Browser active = new Browser().signIn(activeUser);
        Browser idle = new Browser().signIn(idleUser);

        HttpResponse<String> first = idle.get("/api/auth/me");
        long idleSince = System.nanoTime();
        assertThat(first.statusCode()).as("signed in").isEqualTo(200);
        assertThat(Instant.parse(first.headers().firstValue("X-Session-Expires-At").orElseThrow()))
                .as("the running server applies the shortened timeout")
                .isBetween(Instant.now().plusSeconds(50), Instant.now().plusSeconds(61));

        for (int i = 1; i <= 4; i++) { // 4 x 16.5 s = 66 s, with no gap in the active session near 60 s
            Thread.sleep(16_500);
            assertThat(active.get("/api/auth/me").statusCode()).as("active session, request " + i).isEqualTo(200);
        }

        HttpResponse<String> late = idle.get("/api/patients");
        long idleSeconds = (System.nanoTime() - idleSince) / 1_000_000_000;
        assertThat(idleSeconds).isGreaterThan(60);
        assertThat(late.statusCode()).as("idle for " + idleSeconds + " s").isEqualTo(401);
        assertThat(late.body()).doesNotContain("Pia Garcia");
        assertThat(idleTimeoutRows(idleUser)).as("SESSION_IDLE_TIMEOUT rows for the idle user").isEqualTo(1);
        assertThat(active.get("/api/patients").statusCode()).as("the active session still works").isEqualTo(200);
        assertThat(idleTimeoutRows(activeUser)).as("SESSION_IDLE_TIMEOUT rows for the active user").isZero();
        String observed = "1 min limit; idle %d s -> %d; active for the same time -> 200".formatted(idleSeconds, late.statusCode());
        System.out.println("IDLE TIMEOUT: " + observed);
        EvidenceExtension.observed(observed);
    }
}
