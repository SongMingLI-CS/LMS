package com.npu.lms.security;

import com.npu.lms.dto.UserDTO;
import com.npu.lms.entity.RefreshToken;
import com.npu.lms.entity.User;
import com.npu.lms.repository.RefreshTokenRepository;
import com.npu.lms.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.DisabledException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** 每次登录创建一行会话，轮换时原地更换摘要，撤销后该会话的访问令牌全部失效。 */
@Service
public class TokenService {
    private static final Pattern REFRESH_FORMAT = Pattern.compile(
            "v2\\.([1-9][0-9]{0,18})\\.([0-9]{1,19})\\.[A-Za-z0-9_-]{64}");

    @Value("${app.jwt.refresh-ttl-days:7}")
    private long refreshTtlDays;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtTokenProvider tokenProvider;

    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, Long> revokedJti = new ConcurrentHashMap<>();

    /** 密码核验后再次检查锁内账号，禁止以旧密码检查结果签发新版本的会话。 */
    @Transactional
    public JwtResponse startSession(User authenticated) {
        User current = userRepository.lockAccountById(authenticated.getId())
                .orElseThrow(() -> new DisabledException("账号已失效"));
        AccountAccess.checkCurrent(authenticated, current);
        current.setFailedAttempts(0);
        current.setLockedUntil(null);
        RefreshToken session = new RefreshToken();
        session.setUsername(current.getUsername());
        session.setCreatedAt(LocalDateTime.now());
        return issuePair(current, session);
    }

    /**
     * 先按整个凭据的摘要定位会话，随后依次锁账号和会话，核对当前摘要。
     * 签发、存储和旧凭据失效同事务提交，任何一步失败都由 Spring 回滚。
     */
    @Transactional
    public JwtResponse rotateRefreshToken(String rawToken) {
        var fields = REFRESH_FORMAT.matcher(rawToken == null ? "" : rawToken);
        if (!fields.matches()) {
            throw invalidRefresh();
        }
        String hash = sha256(rawToken);
        Long sessionId = refreshTokenRepository.findSessionIdByHash(hash)
                .orElseThrow(TokenService::invalidRefresh);
        long userId = Long.parseLong(fields.group(1));
        long version = Long.parseLong(fields.group(2));
        User current = userRepository.lockAccountById(userId).orElseThrow(TokenService::invalidRefresh);
        if (!AccountAccess.available(current) || current.getTokenVersion() != version) {
            throw invalidRefresh();
        }
        RefreshToken session = refreshTokenRepository.lockSessionById(sessionId)
                .orElseThrow(TokenService::invalidRefresh);
        if (!hash.equals(session.getTokenHash()) || session.isRevoked()
                || !current.getUsername().equals(session.getUsername())
                || session.getExpiry() == null || !session.getExpiry().isAfter(LocalDateTime.now())) {
            throw invalidRefresh();
        }
        return issuePair(current, session);
    }

    private JwtResponse issuePair(User user, RefreshToken session) {
        byte[] random = new byte[48];
        secureRandom.nextBytes(random);
        // ID 与版本只在完整摘要匹配后才可信，不从旧用户名推测归属。
        String raw = "v2." + user.getId() + "." + user.getTokenVersion() + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        session.setTokenHash(sha256(raw));
        session.setExpiry(LocalDateTime.now().plusDays(refreshTtlDays));
        RefreshToken saved = refreshTokenRepository.save(session);
        String access = tokenProvider.generateAccessToken(user, saved.getId());
        var profile = new UserDTO(user.getId(), user.getUsername(), user.getName(), user.getRole());
        return new JwtResponse(access, raw, profile);
    }

    public boolean isSessionActive(JwtTokenProvider.Identity identity) {
        return !isAccessTokenRevoked(identity.jti())
                && refreshTokenRepository.existsByIdAndUsernameAndRevokedFalseAndExpiryAfter(
                        identity.sessionId(), identity.username(), LocalDateTime.now());
    }

    /** 使用已签名的稳定会话编号注销，覆盖并发刷新先一步换掉摘要的情形。 */
    @Transactional
    public void logout(String jwt, String rawToken) {
        var identity = jwt == null ? null : tokenProvider.readIdentity(jwt).orElse(null);
        if (identity != null) {
            refreshTokenRepository.lockSessionById(identity.sessionId())
                    .filter(session -> identity.username().equals(session.getUsername()))
                    .ifPresent(this::revoke);
            revokeAccessToken(identity.jti(), identity.expiry());
        } else if (rawToken != null && REFRESH_FORMAT.matcher(rawToken).matches()) {
            String hash = sha256(rawToken);
            refreshTokenRepository.findSessionIdByHash(hash)
                    .flatMap(refreshTokenRepository::lockSessionById)
                    // 摘要匹配时已证明持有该会话，等待行锁期间轮换也要一并撤销。
                    .ifPresent(this::revoke);
        }
    }

    @Transactional
    public void revokeAllRefreshTokensForUser(String username) {
        refreshTokenRepository.findAllByUsername(username).forEach(this::revoke);
    }

    private void revoke(RefreshToken session) {
        if (!session.isRevoked()) {
            session.setRevoked(true);
            session.setRevokedAt(LocalDateTime.now());
            refreshTokenRepository.save(session);
        }
    }

    public void revokeAccessToken(String jti, Date expiry) {
        if (jti == null || expiry == null) {
            return;
        }
        revokedJti.put(jti, expiry.getTime());
        long now = System.currentTimeMillis();
        revokedJti.entrySet().removeIf(entry -> entry.getValue() < now);
    }

    public boolean isAccessTokenRevoked(String jti) {
        if (jti == null) {
            return false;
        }
        Long expiry = revokedJti.get(jti);
        if (expiry == null) {
            return false;
        }
        if (expiry < System.currentTimeMillis()) {
            revokedJti.remove(jti);
            return false;
        }
        return true;
    }

    private static IllegalArgumentException invalidRefresh() {
        return new IllegalArgumentException("刷新令牌无效或已过期");
    }

    private static String sha256(String input) {
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }
}
