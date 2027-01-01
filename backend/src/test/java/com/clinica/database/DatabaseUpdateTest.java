package com.clinica.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.clinica.support.Evidence;
import com.clinica.support.IntegrationTestBase;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.dao.DataAccessException;

/** docs/DECISIONS.md F9: the tables are changed by a separate command, and the application runs without the owner password. */
class DatabaseUpdateTest extends IntegrationTestBase {

    private String url() {
        return context.getEnvironment().getRequiredProperty("spring.datasource.url");
    }

    private String owner(String what) {
        return context.getEnvironment().getRequiredProperty("spring.sql.init." + what);
    }

    private void command(int expected, String password) {
        assertThat(DatabaseUpdate.run("--owner.url=" + url(), "--owner.username=" + owner("username"),
                "--owner.password=" + password, "--owner.grants=grants")).isEqualTo(expected);
    }

    private void check(String ownerPassword) {
        new DatabaseCheck(jdbc, "grants", ownerPassword);
    }

    @AfterEach
    void leaveTheDatabaseUpdated() {
        command(0, owner("password"));
    }

    @Test
    @Evidence(input = "The application's own settings", expected = "No database scripts at startup and no owner account")
    void theApplicationDoesNotChangeTheTablesAtStartup() throws Exception {
        Properties settings = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        assertThat(settings.getProperty("spring.sql.init.mode")).isEqualTo("never");
        assertThat(settings).doesNotContainKeys("spring.sql.init.username", "spring.sql.init.password");
    }

    @Test
    @Evidence(input = "Startup check with a database from other scripts, with one never updated by the command, then after the command",
            expected = "Refused with the command to run; refused; accepted")
    void theApplicationRefusesTablesThatDoNotMatchIt() {
        check("");
        ownerJdbc.update("UPDATE schema_version SET fingerprint = REPEAT('0', 64)");
        assertThatThrownBy(() -> check("")).isInstanceOf(DatabaseNotReadyException.class).hasMessageContaining("do not match");
        ownerJdbc.execute("DROP TABLE schema_version");
        assertThatThrownBy(() -> check("")).isInstanceOf(DatabaseNotReadyException.class).hasMessageContaining("do not match");
        command(0, owner("password"));
        check("");
    }

    @Test
    @Evidence(input = "Startup check while the owner password is in the application's settings", expected = "Refused; the password is not in the message")
    void theApplicationRefusesToRunWithTheOwnerPassword() {
        assertThatThrownBy(() -> check("owner-secret")).isInstanceOf(DatabaseNotReadyException.class)
                .hasMessageContaining("must not have").hasMessageNotContaining("owner-secret");
    }

    @Test
    @Evidence(input = "The command with no password and with a wrong one", expected = "Exit code 1 both times and the recorded version is unchanged")
    void theCommandFailsClearlyWithoutTheRightPassword() {
        String before = jdbc.queryForObject("SELECT CONCAT(fingerprint, updated_at) FROM schema_version", String.class);
        command(1, "");
        command(1, "wrong");
        assertThat(jdbc.queryForObject("SELECT CONCAT(fingerprint, updated_at) FROM schema_version", String.class)).isEqualTo(before);
    }

    @Test
    @Evidence(input = "The command run again on a database with records", expected = "Exit code 0 and every record is still there")
    void runningTheCommandAgainKeepsTheRecords() {
        long patientsBefore = patients.count();
        command(0, owner("password"));
        assertThat(patients.count()).isEqualTo(patientsBefore).isPositive();
    }

    @Test
    @Evidence(input = "The application's account changes a table, creates one, and edits the recorded version", expected = "MySQL refuses all three")
    void theApplicationAccountCannotChangeTables() {
        for (String sql : List.of("ALTER TABLE patients ADD COLUMN extra INT", "CREATE TABLE extra (id INT)",
                "UPDATE schema_version SET fingerprint = REPEAT('0', 64)")) {
            assertThatThrownBy(() -> jdbc.execute(sql)).as(sql).isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("command denied");
        }
    }
}
