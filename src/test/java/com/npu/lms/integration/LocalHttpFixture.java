package com.npu.lms.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.npu.lms.entity.User;
import com.npu.lms.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** No request, token or credential is printed, including when an assertion fails. */
// Each integration suite gets its own loopback server and real per-IP login budget.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class LocalHttpFixture {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    private final HttpClient client = HttpClient.newBuilder().proxy(ProxySelector.of(null))
            .connectTimeout(Duration.ofSeconds(5)).build();

    static final class Session {
        final long id;
        final String username;
        final String token;
        final String refresh;
        Session(JsonNode data) {
            id = data.path("user").path("id").asLong();
            username = data.path("user").path("username").asText();
            token = data.path("token").asText();
            refresh = data.path("refreshToken").asText();
            assertThat(id).isPositive();
            assertThat(token.isBlank() || refresh.isBlank()).isFalse();
        }
    }

    Session enroll(String role) throws Exception {
        String name = "it-" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        User user = new User();
        user.setUsername(name);
        user.setName("Fixture " + role);
        user.setPassword(encoder.encode(password));
        user.setVerified(true);
        user.setRole(role);
        users.saveAndFlush(user);
        return new Session(json(call(null, "POST", "/login", Map.of("username", name, "password", password)), 200));
    }

    HttpResponse<byte[]> call(Session actor, String method, String path, Object body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15));
        if (actor != null) builder.header("Authorization", "Bearer " + actor.token);
        if (body != null) builder.header("Content-Type", "application/json");
        return client.send(builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body))).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    JsonNode json(HttpResponse<byte[]> response, int expected) throws Exception {
        assertThat(response.statusCode()).as(response.uri().getPath()).isEqualTo(expected);
        return mapper.readTree(response.body());
    }

    List<HttpResponse<byte[]>> race(Callable<HttpResponse<byte[]>> left, Callable<HttpResponse<byte[]>> right)
            throws Exception {
        var ready = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> { ready.await(10, TimeUnit.SECONDS); return left.call(); });
            var b = workers.submit(() -> { ready.await(10, TimeUnit.SECONDS); return right.call(); });
            return List.of(a.get(25, TimeUnit.SECONDS), b.get(25, TimeUnit.SECONDS));
        }
    }
}
