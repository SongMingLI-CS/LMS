package com.npu.lms.security;

import com.npu.lms.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtTokenProviderTest {

    private JwtTokenProvider provider;

    @BeforeEach
    void setUp() {
        provider = testProvider();
    }

    static JwtTokenProvider testProvider() {
        var provider = new JwtTokenProvider();
        // 64+ 字节密钥，满足 HS512 要求
        ReflectionTestUtils.setField(provider, "secretString",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        ReflectionTestUtils.setField(provider, "accessTtlMinutes", 15L);
        provider.init();
        return provider;
    }

    @Test
    void generatesAndValidatesToken() {
        User user = new User();
        user.setUsername("alice");
        user.setId(2L);
        user.setVerified(true);
        user.setRole("USER");
        user.setName("Alice");
        user.setTokenVersion(3L);

        String token = provider.generateAccessToken(user, 17L);

        assertTrue(provider.validateToken(token));
        var identity = provider.readIdentity(token).orElseThrow();
        assertEquals(2L, identity.userId());
        assertEquals(17L, identity.sessionId());
        assertEquals("alice", provider.getUsernameFromToken(token));
        assertEquals(3L, provider.getTokenVersionFromToken(token));
        assertNotNull(provider.getJtiFromToken(token));
        assertNotNull(provider.getExpirationFromToken(token));
    }

    @Test
    void rejectsTamperedToken() {
        User user = new User();
        user.setUsername("alice");
        user.setId(2L);
        user.setVerified(true);
        user.setRole("USER");
        String token = provider.generateAccessToken(user, 17L);

        assertFalse(provider.validateToken(token + "x"));
    }
}
