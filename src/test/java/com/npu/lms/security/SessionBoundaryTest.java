package com.npu.lms.security;

import com.npu.lms.controller.AuthController;
import com.npu.lms.entity.User;
import com.npu.lms.repository.RefreshTokenRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionBoundaryTest {
    private final JwtTokenProvider provider = mock(JwtTokenProvider.class);
    private final UserDetailsServiceImpl details = mock(UserDetailsServiceImpl.class);
    private final TokenService tokens = mock(TokenService.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter();
    private final User reader = AccountBoundaryTest.account(2L, "reader", "ROLE_USER");
    private final JwtTokenProvider.Identity identity = new JwtTokenProvider.Identity(
            2L, 17L, 4L, "reader", "jti", new Date(System.currentTimeMillis() + 60_000));

    @BeforeEach
    void init() {
        ReflectionTestUtils.setField(filter, "tokenProvider", provider);
        ReflectionTestUtils.setField(filter, "userDetailsService", details);
        ReflectionTestUtils.setField(filter, "tokenService", tokens);
        when(provider.readIdentity("synthetic")).thenReturn(Optional.of(identity));
        when(tokens.isSessionActive(identity)).thenReturn(true);
        when(details.loadUserById(2L)).thenReturn(reader);
    }

    @AfterEach
    void reset() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer synthetic");
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
    }

    @ParameterizedTest
    @ValueSource(strings = {"disabled", "unverified", "locked", "unknown", "invalid", "legacy",
            "new-owner", "renamed", "changed-version", "revoked"})
    void matchingNameAndVersionAloneDoNotEstablishIdentity(String kind) throws Exception {
        switch (kind) {
            case "disabled" -> reader.setRole("DISABLED");
            case "unverified" -> reader.setVerified(false);
            case "locked" -> reader.setLockedUntil(LocalDateTime.now().plusMinutes(1));
            case "unknown" -> reader.setRole("UNKNOWN");
            case "invalid" -> reader.setRole("ROLE_ROLE_SUPERADMIN");
            case "legacy" -> when(provider.readIdentity("synthetic")).thenReturn(Optional.empty());
            case "new-owner" -> reader.setId(3L);
            case "renamed" -> reader.setUsername("other");
            case "changed-version" -> reader.setTokenVersion(5L);
            case "revoked" -> when(tokens.isSessionActive(identity)).thenReturn(false);
        }
        authenticate();
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void activeVerifiedReaderRetainsTheirOwnIdentity() throws Exception {
        authenticate();
        var authenticated = SecurityContextHolder.getContext().getAuthentication();
        assertSame(reader, authenticated.getPrincipal());
        assertEquals("ROLE_USER", authenticated.getAuthorities().iterator().next().getAuthority());
        verify(details, never()).loadUserByUsername(anyString());
    }

    @Test
    void refreshRefusesDisabledAccount() {
        var controller = new AuthController();
        ReflectionTestUtils.setField(controller, "tokenService", tokens);
        when(tokens.rotateRefreshToken("opaque")).thenThrow(new IllegalArgumentException("invalid"));
        var response = controller.refreshToken(Map.of("refreshToken", "opaque"));
        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    void oldUsernameOnlyRefreshRecordIsNotProofOfIdentity() {
        var repository = mock(RefreshTokenRepository.class);
        var service = new TokenService();
        ReflectionTestUtils.setField(service, "refreshTokenRepository", repository);
        assertThrows(IllegalArgumentException.class, () -> service.rotateRefreshToken("old-format"));
        verifyNoInteractions(repository);
    }
}
