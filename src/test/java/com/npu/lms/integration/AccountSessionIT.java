package com.npu.lms.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "app.mail.enabled=false"})
@EnabledIfEnvironmentVariable(named = "LMS_MYSQL_IT", matches = "true")
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/lms_it_[a-z0-9_]+(\\?.*)?")
class AccountSessionIT extends LocalHttpFixture {
    @Test
    void oneRefreshWinsAndLogoutRevokesTheWholeSession() throws Exception {
        var user = enroll("USER");
        String path = "/api/auth/refresh";
        var body = Map.of("refreshToken", user.refresh);
        var responses = race(() -> call(null, "POST", path, body), () -> call(null, "POST", path, body));
        assertThat(responses.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 401);
        var fresh = new Session(json(responses.stream().filter(r -> r.statusCode() == 200).findFirst().orElseThrow(), 200));
        assertThat(call(fresh, "GET", "/api/profile/me", null).statusCode()).isEqualTo(200);
        assertThat(call(user, "POST", "/api/auth/logout", body).statusCode()).isEqualTo(200);
        assertThat(call(fresh, "GET", "/api/profile/me", null).statusCode()).isEqualTo(401);
        assertThat(call(null, "POST", path, Map.of("refreshToken", fresh.refresh)).statusCode()).isEqualTo(401);
    }

    @Test
    void concurrentLogoutLeavesNoActiveSession() throws Exception {
        var user = enroll("ROLE_USER");
        var body = Map.of("refreshToken", user.refresh);
        var pair = race(() -> call(null, "POST", "/api/auth/refresh", body),
                () -> call(user, "POST", "/api/auth/logout", body));
        assertThat(pair.get(0).statusCode()).isIn(200, 401);
        assertThat(pair.get(1).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE username=? AND revoked=0",
                Integer.class, user.username)).isZero();
        assertThat(call(user, "GET", "/api/profile/me", null).statusCode()).isEqualTo(401);
    }

    @Test
    void disabledReaderKeepsIdentityButLosesBothTokens() throws Exception {
        var reader = enroll("ROLE_USER");
        var staff = enroll("ADMIN");
        var supervisor = enroll("ROLE_SUPERADMIN");
        String path = "/api/users/" + reader.id;
        assertThat(call(null, "GET", "/api/users", null).statusCode()).isEqualTo(401);
        assertThat(call(reader, "GET", "/api/users", null).statusCode()).isEqualTo(403);
        assertThat(call(staff, "GET", path, null).statusCode()).isEqualTo(403);
        assertThat(call(staff, "GET", "/api/users/search", null).statusCode()).isEqualTo(403);
        assertThat(call(supervisor, "DELETE", "/api/users/" + supervisor.id, null).statusCode()).isEqualTo(400);
        assertThat(call(supervisor, "DELETE", path, null).statusCode()).isEqualTo(204);
        var result = json(call(supervisor, "GET", path, null), 200);
        assertThat(result.path("disabled").asBoolean()).isTrue();
        assertThat(result.has("password") || result.has("verificationCode")).isFalse();
        assertThat(users.findByUsername(reader.username).orElseThrow().getId()).isEqualTo(reader.id);
        assertThat(call(reader, "GET", "/api/profile/me", null).statusCode()).isEqualTo(401);
        assertThat(call(null, "POST", "/api/auth/refresh", Map.of("refreshToken", reader.refresh)).statusCode())
                .isEqualTo(401);
    }
}
