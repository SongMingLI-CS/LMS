package com.npu.lms.security;

import com.npu.lms.entity.RefreshToken;
import com.npu.lms.entity.User;
import com.npu.lms.repository.RefreshTokenRepository;
import com.npu.lms.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.DisabledException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TokenServiceTest {
    private final RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final JwtTokenProvider provider = mock(JwtTokenProvider.class);
    private final TokenService service = new TokenService();
    private final User user = AccountBoundaryTest.account(2L, "reader", "ROLE_USER");
    private RefreshToken stored;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "refreshTtlDays", 7L);
        ReflectionTestUtils.setField(service, "refreshTokenRepository", repository);
        ReflectionTestUtils.setField(service, "userRepository", users);
        ReflectionTestUtils.setField(service, "tokenProvider", provider);
        when(users.lockAccountById(2L)).thenReturn(Optional.of(user));
        when(repository.save(any())).thenAnswer(invocation -> {
            stored = invocation.getArgument(0);
            stored.setId(17L);
            return stored;
        });
        when(repository.findSessionIdByHash(anyString())).thenAnswer(invocation ->
                stored != null && stored.getTokenHash().equals(invocation.getArgument(0))
                        ? Optional.of(17L) : Optional.empty());
        when(repository.lockSessionById(17L)).thenAnswer(ignored -> Optional.ofNullable(stored));
        when(provider.generateAccessToken(user, 17L)).thenReturn("access");
    }

    @Test
    void issueRefreshTokenStoresHashNotRaw() {
        String raw = service.startSession(user).getRefreshToken();
        assertNotNull(raw);
        assertEquals("reader", stored.getUsername());
        assertNotEquals(raw, stored.getTokenHash());
        assertEquals(64, stored.getTokenHash().length());
    }

    @Test
    void rotateRefreshTokenReturnsSameIdentityAndInvalidatesPredecessor() {
        var session = service.startSession(user);
        String before = stored.getTokenHash();
        var next = service.rotateRefreshToken(session.getRefreshToken());
        assertEquals(2L, next.getUser().getId());
        assertEquals("reader", next.getUser().getUsername());
        assertEquals(17L, stored.getId());
        assertNotEquals(before, stored.getTokenHash());
        assertNotEquals(session.getRefreshToken(), next.getRefreshToken());
        assertThrows(IllegalArgumentException.class, () -> service.rotateRefreshToken(session.getRefreshToken()));
        verify(repository, times(2)).save(any());
    }

    @Test
    void stalePreReadCannotConsumeAlreadyRotatedSession() {
        var session = service.startSession(user);
        var next = service.rotateRefreshToken(session.getRefreshToken());
        String currentHash = stored.getTokenHash();
        // 模拟另一事务在第一笔提交前已经查到同一行编号。
        when(repository.findSessionIdByHash(anyString())).thenReturn(Optional.of(17L));
        assertThrows(IllegalArgumentException.class, () -> service.rotateRefreshToken(session.getRefreshToken()));
        assertEquals(currentHash, stored.getTokenHash());
        assertDoesNotThrow(() -> service.rotateRefreshToken(next.getRefreshToken()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"revoked", "expired", "disabled", "unverified", "locked", "wrong-version",
            "wrong-owner", "unknown-role", "missing-user"})
    void rejectsInvalidCurrentAccountOrSession(String reason) {
        var session = service.startSession(user);
        switch (reason) {
            case "revoked" -> stored.setRevoked(true);
            case "expired" -> stored.setExpiry(LocalDateTime.now());
            case "disabled" -> user.setRole(User.DISABLED);
            case "unverified" -> user.setVerified(false);
            case "locked" -> user.setLockedUntil(LocalDateTime.now().plusMinutes(1));
            case "wrong-version" -> user.setTokenVersion(5L);
            case "wrong-owner" -> stored.setUsername("other");
            case "unknown-role" -> user.setRole("ROLE_ROLE_ADMIN");
            case "missing-user" -> when(users.lockAccountById(2L)).thenReturn(Optional.empty());
        }
        assertThrows(IllegalArgumentException.class, () -> service.rotateRefreshToken(session.getRefreshToken()));
        verify(repository, times(1)).save(any());
    }

    @Test
    void loginUsesCurrentRowAndRejectsPasswordChangeDuringAuthentication() {
        var prior = AccountBoundaryTest.account(2L, "reader", "USER");
        user.setTokenVersion(5);
        assertThrows(DisabledException.class, () -> service.startSession(prior));
        verify(repository, never()).save(any());
    }

    @Test
    void revokeAllRefreshTokensForUser() {
        RefreshToken first = new RefreshToken();
        RefreshToken second = new RefreshToken();
        when(repository.findAllByUsername("reader")).thenReturn(List.of(first, second));
        service.revokeAllRefreshTokensForUser("reader");
        assertTrue(first.isRevoked());
        assertTrue(second.isRevoked());
    }

    @Test
    void logoutWithValidAccessTokenRevokesAlreadyRotatedSuccessor() {
        var old = service.startSession(user);
        var next = service.rotateRefreshToken(old.getRefreshToken());
        var identity = new JwtTokenProvider.Identity(2L, 17L, 4L, "reader", "jti",
                new Date(System.currentTimeMillis() + 60_000));
        when(provider.readIdentity(old.getToken())).thenReturn(Optional.of(identity));
        service.logout(old.getToken(), old.getRefreshToken());
        assertTrue(stored.isRevoked());
        assertThrows(IllegalArgumentException.class, () -> service.rotateRefreshToken(next.getRefreshToken()));
    }

    @Test
    void logoutWithOnlyRefreshTokenRevokesCurrentSession() {
        var session = service.startSession(user);
        service.logout(null, session.getRefreshToken());
        assertTrue(stored.isRevoked());
        assertThrows(IllegalArgumentException.class, () -> service.rotateRefreshToken(session.getRefreshToken()));
    }

    @Test
    void accessTokenRevocation() {
        String jti = "jti-123";
        Date expiry = new Date(System.currentTimeMillis() + 60_000);
        assertFalse(service.isAccessTokenRevoked(jti));
        service.revokeAccessToken(jti, expiry);
        assertTrue(service.isAccessTokenRevoked(jti));
    }
}
