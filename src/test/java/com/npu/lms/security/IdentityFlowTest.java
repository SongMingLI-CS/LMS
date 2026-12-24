package com.npu.lms.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.npu.lms.controller.AuthController;
import com.npu.lms.dto.ChangePasswordRequest;
import com.npu.lms.entity.RefreshToken;
import com.npu.lms.entity.User;
import com.npu.lms.repository.RefreshTokenRepository;
import com.npu.lms.repository.UserRepository;
import com.npu.lms.service.AuditLogService;
import com.npu.lms.service.ProfileService;
import com.npu.lms.service.UserService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/** 用真实 Spring 登录提供程序、JWT 编解码及过滤器走通 HTTP 处理方法，仓储和审计均替身。 */
class IdentityFlowTest {
    private final User reader = AccountBoundaryTest.account(2L, "reader", "USER");
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository sessions = mock(RefreshTokenRepository.class);
    private final TokenService tokens = new TokenService();
    private final AuthController auth = new AuthController();
    private final UserDetailsServiceImpl details = new UserDetailsServiceImpl();
    private final JwtTokenProvider jwt = JwtTokenProviderTest.testProvider();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final LoginRequest login = new LoginRequest();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private RefreshToken stored;

    @BeforeEach
    void init() {
        login.setUsername("reader");
        login.setPassword("synthetic-password");
        reader.setPassword(encoder.encode(login.getPassword()));
        when(users.findByUsername("reader")).thenReturn(Optional.of(reader));
        when(users.findById(2L)).thenReturn(Optional.of(reader));
        when(users.lockAccountById(2L)).thenReturn(Optional.of(reader));
        when(users.lockAccountByUsername("reader")).thenReturn(Optional.of(reader));
        when(sessions.save(any())).thenAnswer(invocation -> {
            stored = invocation.getArgument(0);
            stored.setId(13L);
            return stored;
        });
        when(sessions.findSessionIdByHash(anyString())).thenAnswer(invocation ->
                stored != null && stored.getTokenHash().equals(invocation.getArgument(0))
                        ? Optional.of(13L) : Optional.empty());
        when(sessions.lockSessionById(13L)).thenAnswer(ignored -> Optional.ofNullable(stored));
        when(sessions.findAllByUsername("reader")).thenAnswer(ignored -> List.of(stored));
        when(sessions.existsByIdAndUsernameAndRevokedFalseAndExpiryAfter(eq(13L), eq("reader"), any()))
                .thenAnswer(ignored -> stored != null && !stored.isRevoked());
        setField(details, "entityManager", mock(EntityManager.class));
        setField(details, "userRepository", users);
        setField(tokens, "refreshTtlDays", 7L);
        setField(tokens, "refreshTokenRepository", sessions);
        setField(tokens, "userRepository", users);
        setField(tokens, "tokenProvider", jwt);
        var dao = new DaoAuthenticationProvider();
        dao.setUserDetailsService(details);
        dao.setPasswordEncoder(encoder);
        var attempts = new LoginAttemptService();
        setField(attempts, "userRepository", users);
        setField(attempts, "maxFailedAttempts", 5);
        setField(attempts, "lockDurationMinutes", 15L);
        setField(auth, "authenticationManager", new ProviderManager(dao));
        setField(auth, "loginAttemptService", attempts);
        setField(auth, "tokenService", tokens);
        setField(auth, "auditLogService", mock(AuditLogService.class));
        setField(auth, "rateLimiter", new RateLimiter());
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    private boolean authenticated(String access, TokenService service) throws Exception {
        SecurityContextHolder.clearContext();
        var filter = new JwtAuthenticationFilter();
        setField(filter, "tokenProvider", jwt);
        setField(filter, "tokenService", service);
        setField(filter, "userDetailsService", details);
        var bearer = new MockHttpServletRequest();
        bearer.addHeader("Authorization", "Bearer " + access);
        filter.doFilter(bearer, new MockHttpServletResponse(), new MockFilterChain());
        return SecurityContextHolder.getContext().getAuthentication() != null;
    }

    private JwtResponse loginSuccessfully() {
        var response = auth.authenticateUser(login, request);
        assertEquals(200, response.getStatusCode().value());
        return assertInstanceOf(JwtResponse.class, response.getBody());
    }

    @ParameterizedTest
    @ValueSource(strings = {"USER", "ROLE_USER"})
    void loginRefreshReplayAndPersistedLogout(String role) throws Exception {
        reader.setRole(role);
        reader.setFailedAttempts(2);
        JwtResponse issued = loginSuccessfully();
        assertEquals(0, reader.getFailedAttempts());
        var json = new ObjectMapper().valueToTree(issued);
        assertEquals(3, json.size());
        assertEquals(4, json.get("user").size());
        assertEquals(2L, json.get("user").get("id").asLong());
        assertTrue(authenticated(issued.getToken(), tokens));

        var old = Map.of("refreshToken", issued.getRefreshToken());
        var result = auth.refreshToken(old);
        assertEquals(200, result.getStatusCode().value());
        var next = assertInstanceOf(JwtResponse.class, result.getBody());
        assertTrue(authenticated(next.getToken(), tokens));
        assertEquals(401, auth.refreshToken(old).getStatusCode().value());

        var refreshed = Map.of("refreshToken", next.getRefreshToken());
        assertEquals(200, auth.logout(old, "Bearer " + issued.getToken()).getStatusCode().value());
        var anotherServer = new TokenService();
        setField(anotherServer, "refreshTokenRepository", sessions);
        assertFalse(authenticated(issued.getToken(), anotherServer));
        assertFalse(authenticated(next.getToken(), anotherServer));
        assertEquals(401, auth.refreshToken(refreshed).getStatusCode().value());
    }

    @Test
    void disablingAReaderRetainsRecordAndRejectsAllThreeSessionEntrypoints() throws Exception {
        var session = loginSuccessfully();
        AccountBoundaryTest.signIn(AccountBoundaryTest.account(1L, "manager", "SUPERADMIN"));
        when(users.lockAccountById(1L)).thenReturn(
                Optional.of(AccountBoundaryTest.account(1L, "manager", "ROLE_SUPERADMIN")));
        var service = new UserService();
        setField(service, "userRepository", users);
        setField(service, "events", mock(ApplicationEventPublisher.class));
        setField(service, "tokenService", tokens);
        assertTrue(service.deleteUser(2L));
        verify(users, never()).deleteById(any());
        assertFalse(authenticated(session.getToken(), tokens));
        assertEquals(401, auth.authenticateUser(login, request).getStatusCode().value());
        assertEquals(401, auth.refreshToken(Map.of("refreshToken", session.getRefreshToken()))
                .getStatusCode().value());
    }

    @Test
    void profilePasswordChangeInvalidatesCodeAndBothSessionTokens() throws Exception {
        var session = loginSuccessfully();
        assertTrue(authenticated(session.getToken(), tokens));
        reader.setVerificationCode("123456");
        var profile = new ProfileService();
        setField(profile, "userRepository", users);
        setField(profile, "passwordEncoder", encoder);
        setField(profile, "tokenService", tokens);
        var change = new ChangePasswordRequest();
        change.setOldPassword(login.getPassword());
        change.setNewPassword("new-synthetic-password");
        profile.changePassword(change);
        assertNull(reader.getVerificationCode());
        assertFalse(authenticated(session.getToken(), tokens));
        assertEquals(401, auth.refreshToken(Map.of("refreshToken", session.getRefreshToken()))
                .getStatusCode().value());
        assertEquals(401, auth.authenticateUser(login, request).getStatusCode().value());
        login.setPassword(change.getNewPassword());
        assertDoesNotThrow(this::loginSuccessfully);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ROLE_SUPERADMIN", "DISABLED", "UNKNOWN", "pending"})
    void invalidOrUnverifiedLoginDoesNotCreateSession(String role) {
        if (role.equals("pending")) {
            reader.setVerified(false);
        } else {
            reader.setRole(role);
        }
        assertEquals(401, auth.authenticateUser(login, request).getStatusCode().value());
        verify(sessions, never()).save(any());
    }

    @Test
    void repeatedFailuresStillLockLogin() {
        login.setPassword("incorrect");
        for (int i = 0; i < 5; i++) {
            assertEquals(401, auth.authenticateUser(login, request).getStatusCode().value());
        }
        assertEquals(423, auth.authenticateUser(login, request).getStatusCode().value());
        verify(sessions, never()).save(any());
    }
}
