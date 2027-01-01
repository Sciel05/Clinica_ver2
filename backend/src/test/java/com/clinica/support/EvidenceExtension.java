package com.clinica.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;

/**
 * Appends one line per test to target/test-evidence.csv for the paper (docs/SECURITY_SPEC.md 12): date, commit,
 * environment, test, input, expected result, result, tester and detail. The detail is the failure message, or what
 * the test observed if it reported that. A test that does not state its input and expected result fails.
 */
public class EvidenceExtension implements TestWatcher, BeforeEachCallback, AfterTestExecutionCallback {

    private static final Path FILE = Path.of("target", "test-evidence.csv");
    private static final String HEADER = "date,commit,environment,test,input,expected,result,tester,detail";
    private static final String COMMIT = git();
    private static final String ENVIRONMENT = "java " + System.getProperty("java.version") + "; "
            + System.getProperty("os.name") + "; MySQL via CLINICA_TEST_DB_URL";

    private record Description(String input, String expected) {}

    private static final ThreadLocal<Description> DESCRIBED = new ThreadLocal<>();
    private static final ThreadLocal<String> OBSERVED = new ThreadLocal<>();

    /** For parameterized tests, where each case has its own input and expected result. */
    public static void describe(String input, String expected) {
        DESCRIBED.set(new Description(input, expected));
    }

    /** What actually happened, for the detail column of a passing test. */
    public static void observed(String actual) {
        OBSERVED.set(actual);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        DESCRIBED.remove();
        OBSERVED.remove();
    }

    @Override
    public void afterTestExecution(ExtensionContext context) {
        Description d = description(context);
        if (context.getExecutionException().isEmpty() && (d.input().isBlank() || d.expected().isBlank())) {
            throw new IllegalStateException("State this test's input and expected result: @Evidence or EvidenceExtension.describe");
        }
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        write(context, "PASS", OBSERVED.get());
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        write(context, "FAIL", String.valueOf(cause.getMessage()));
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        write(context, "ABORTED", String.valueOf(cause.getMessage()));
    }

    private static Description description(ExtensionContext context) {
        if (DESCRIBED.get() != null) {
            return DESCRIBED.get();
        }
        return context.getTestMethod().map(m -> m.getAnnotation(Evidence.class))
                .map(e -> new Description(e.input(), e.expected())).orElse(new Description("", ""));
    }

    private static synchronized void write(ExtensionContext context, String result, String detail) {
        try {
            Files.createDirectories(FILE.getParent());
            if (Files.exists(FILE)) {
                List<String> lines = Files.readAllLines(FILE, StandardCharsets.UTF_8);
                if (!lines.isEmpty() && !lines.get(0).equals(HEADER)) { // written by an older version with other columns
                    Files.move(FILE, FILE.resolveSibling("test-evidence-before-" + System.currentTimeMillis() + ".csv"));
                }
            }
            if (Files.notExists(FILE)) {
                Files.writeString(FILE, HEADER + "\n", StandardCharsets.UTF_8);
            }
            Description d = description(context);
            String test = context.getRequiredTestClass().getSimpleName() + "." + context.getDisplayName();
            String line = String.join(",", Instant.now().toString(), COMMIT, csv(ENVIRONMENT), csv(test), csv(d.input()),
                    csv(d.expected()), result, csv(System.getProperty("user.name")), csv(detail)) + "\n";
            Files.writeString(FILE, line, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write the test evidence", e);
        }
    }

    private static String csv(String value) {
        String flat = Optional.ofNullable(value).orElse("").replace("\r", " ").replace("\n", " ");
        return "\"" + flat.replace("\"", "\"\"") + "\"";
    }

    /** The commit under test, marked "-dirty" when the working tree has uncommitted changes. */
    private static String git() {
        try {
            Process p = new ProcessBuilder("git", "describe", "--always", "--dirty", "--exclude=*").redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return p.waitFor() == 0 && !out.isEmpty() ? out : "unknown";
        } catch (IOException | InterruptedException e) {
            return "unknown";
        }
    }
}
