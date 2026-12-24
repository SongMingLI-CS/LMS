package com.npu.lms.integration;

import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.SystemConfigRepository;
import com.npu.lms.service.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "app.mail.enabled=false"})
@EnabledIfEnvironmentVariable(named = "LMS_MYSQL_IT", matches = "true")
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/lms_it_[a-z0-9_]+(\\?.*)?")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SystemConfigPolicyIT extends LocalHttpFixture {
    private static final String PATH = "/api/config";
    private static final String LOAN = "LOAN_PERIOD_DAYS";
    private static final Map<String, String> SEEDED = Map.of(
            LOAN, "30", "RESERVATION_EXPIRY_DAYS", "3", "MAX_BORROW_LIMIT", "5", "MAX_RENEWAL_LIMIT", "1");

    @Autowired SystemConfigService rules;
    @Autowired SystemConfigRepository configs;
    @Autowired TransactionTemplate tx;
    @Autowired Clock clock;
    private Session supervisor;
    private Session staff;
    private Session reader;

    @BeforeAll
    void setup() throws Exception {
        supervisor = enroll("ROLE_SUPERADMIN");
        staff = enroll("ADMIN");
        reader = enroll("ROLE_USER");
    }

    @AfterEach
    void restoreSeededValues() {
        SecurityContextHolder.clearContext();
        SEEDED.forEach(this::setDirectly);
    }

    private void setDirectly(String key, String value) {
        jdbc.update("UPDATE system_config SET config_value=? WHERE config_key=?", value, key);
    }

    private String stored(String key) {
        return jdbc.queryForObject("SELECT config_value FROM system_config WHERE config_key=?", String.class, key);
    }

    private void as(Session actor) {
        var user = users.findById(actor.id).orElseThrow();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
    }

    @Test
    void onlySupervisorCanInspectOrWriteRules() throws Exception {
        for (Session actor : new Session[]{null, reader, staff}) {
            int denied = actor == null ? 401 : 403;
            assertThat(call(actor, "GET", PATH, null).statusCode()).isEqualTo(denied);
            assertThat(call(actor, "PUT", PATH + "/" + LOAN, Map.of("value", 14)).statusCode()).isEqualTo(denied);
        }
        assertThat(stored(LOAN)).isEqualTo("30");
        assertThat(json(call(supervisor, "GET", PATH, null), 200).size()).isEqualTo(4);
    }

    @Test
    void internalAdministrativeOperationsAlsoRequireSupervisor() {
        as(staff);
        assertThatThrownBy(rules::getAllConfigs).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> rules.updateConfig(LOAN, "14")).isInstanceOf(AccessDeniedException.class);
        assertThat(stored(LOAN)).isEqualTo("30");
        assertThat(rules.getLoanPeriodDays()).isEqualTo(30);
    }

    @ParameterizedTest
    @CsvSource({"LOAN_PERIOD_DAYS,0", "LOAN_PERIOD_DAYS,1.5", "RESERVATION_EXPIRY_DAYS,-1",
            "RESERVATION_EXPIRY_DAYS,0", "MAX_BORROW_LIMIT,0", "MAX_BORROW_LIMIT,2147483648",
            "MAX_RENEWAL_LIMIT,-1", "MAX_RENEWAL_LIMIT,abc", "LOAN_PERIOD_DAYS,2147483647",
            "RESERVATION_EXPIRY_DAYS,2147483647"})
    void malformedOrUnrepresentableValuesAreRejectedBeforeMutation(String key, String input) throws Exception {
        var body = json(call(supervisor, "PUT", PATH + "/" + key, Map.of("value", input)), 400);
        assertThat(body.path("message").asText()).isNotBlank();
        assertThat(stored(key)).isEqualTo(SEEDED.get(key));
    }

    @Test
    void onlyKnownExistingRulesCanBeChanged() throws Exception {
        jdbc.update("INSERT INTO system_config (config_key, config_value) VALUES ('FIXTURE_OTHER', '15')");
        try {
            for (String key : new String[]{"UNKNOWN", "FIXTURE_OTHER", "loan_period_days"}) {
                var body = json(call(supervisor, "PUT", PATH + "/" + key, Map.of("value", "12")), 404);
                assertThat(body.path("message").asText()).isNotBlank();
            }
            assertThat(stored("FIXTURE_OTHER")).isEqualTo("15");
            assertThat(stored(LOAN)).isEqualTo("30");
        } finally {
            jdbc.update("DELETE FROM system_config WHERE config_key='FIXTURE_OTHER'");
        }
    }

    @Test
    void committedValuesCanBeReadWithoutRestartIncludingZeroRenewals() throws Exception {
        for (var item : Map.of(LOAN, "14", "RESERVATION_EXPIRY_DAYS", "7", "MAX_BORROW_LIMIT", "300",
                "MAX_RENEWAL_LIMIT", "0").entrySet()) {
            var body = json(call(supervisor, "PUT", PATH + "/" + item.getKey(),
                    Map.of("value", item.getValue())), 200);
            assertThat(body.path("configValue").asText()).isEqualTo(item.getValue());
        }
        assertThat(rules.getLoanPeriodDays()).isEqualTo(14);
        assertThat(rules.getReservationExpiryDays()).isEqualTo(7);
        assertThat(rules.getMaxBorrowLimit()).isEqualTo(300);
        assertThat(rules.getMaxRenewalLimit()).isZero();
    }

    @Test
    void acceptsTheLastRepresentableDateAndRejectsTheNextDay() throws Exception {
        long last = ChronoUnit.DAYS.between(LocalDate.now(clock), LocalDate.of(9999, 12, 31));
        for (String key : new String[]{LOAN, "RESERVATION_EXPIRY_DAYS"}) {
            var path = PATH + "/" + key;
            json(call(supervisor, "PUT", path, Map.of("value", last)), 200);
            json(call(supervisor, "PUT", path, Map.of("value", last + 1)), 400);
            assertThat(stored(key)).isEqualTo(Long.toString(last));
        }
    }

    @Test
    void validRuleIsNeverPublishedBeforeCommitOrAfterRollback() {
        as(supervisor);
        int concurrent = tx.execute(status -> {
            rules.updateConfig(LOAN, "22");
            configs.flush();
            assertThat(stored(LOAN)).isEqualTo("22");
            status.setRollbackOnly();
            return CompletableFuture.supplyAsync(rules::getLoanPeriodDays).orTimeout(10, TimeUnit.SECONDS).join();
        });
        assertThat(stored(LOAN)).isEqualTo("30");
        assertThat(rules.getLoanPeriodDays()).isEqualTo(30);
        assertThat(concurrent).isEqualTo(30);
    }

    @Test
    void seesCommittedChangesFromAnotherWriterAndRejectsCorruptStoredValues() {
        setDirectly(LOAN, "18");
        assertThat(rules.getLoanPeriodDays()).isEqualTo(18);
        setDirectly(LOAN, "no-number");
        assertThatThrownBy(rules::getLoanPeriodDays).isInstanceOf(CirculationConflictException.class);
        assertThat(rules.getMaxBorrowLimit()).isEqualTo(5);
    }
}
