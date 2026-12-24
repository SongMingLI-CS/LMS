package com.npu.lms.security;

import com.npu.lms.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value; // 导入 @Value
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct; // 导入 PostConstruct
import java.security.Key;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

@Component
public class JwtTokenProvider {

    // 1. 从 application.properties 注入密钥
    @Value("${app.jwt.secret}")
    private String secretString;

    // 2. 访问令牌有效期（分钟），默认 15 分钟（P0：短期访问令牌）
    @Value("${app.jwt.access-ttl-minutes:15}")
    private long accessTtlMinutes;

    private Key key;

    // 3. 在构造函数执行后，初始化密钥
    @PostConstruct
    protected void init() {
        // 将字符串密钥转换为 Key 对象
        this.key = Keys.hmacShaKeyFor(secretString.getBytes());
    }

    /**
     * 生成短期访问令牌（含 jti 与 tokenVersion，用于撤销与改密失效）
     */
    public String generateAccessToken(User user, Long sessionId) {
        if (user.getId() == null || sessionId == null || !AccountAccess.available(user)) {
            throw new IllegalArgumentException("账号或会话无效");
        }
        Date now = new Date();
        Date validity = new Date(now.getTime() + accessTtlMinutes * 60_000L);

        return Jwts.builder()
                .setSubject(user.getUsername()) // 用户名 (学号)
                .setId(UUID.randomUUID().toString()) // jti，用于登出撤销
                .claim("uid", user.getId())
                .claim("sid", sessionId)
                .claim("tv", user.getTokenVersion()) // 令牌版本，改密后失效
                .setIssuedAt(now)
                .setExpiration(validity)
                .signWith(key, SignatureAlgorithm.HS512) // 使用 HS512 签名
                .compact();
    }

    public record Identity(long userId, long sessionId, long version, String username, String jti, Date expiry) {}

    /** 旧格式仅有可回收的用户名，不能用当前同名用户推断原身份。 */
    public Optional<Identity> readIdentity(String token) {
        try {
            Claims claims = parseClaims(token);
            if (!(claims.get("uid") instanceof Number uid) || uid.longValue() <= 0
                    || !(claims.get("sid") instanceof Number sid) || sid.longValue() <= 0
                    || !(claims.get("tv") instanceof Number version) || version.longValue() < 0
                    || claims.getId() == null || claims.getId().isBlank()
                    || claims.getSubject() == null || claims.getSubject().isBlank()
                    || claims.getExpiration() == null || !claims.getExpiration().after(new Date())) {
                return Optional.empty();
            }
            return Optional.of(new Identity(uid.longValue(), sid.longValue(), version.longValue(),
                    claims.getSubject(), claims.getId(), claims.getExpiration()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public boolean validateToken(String token) {
        return readIdentity(token).isPresent();
    }

    public String getUsernameFromToken(String token) {
        return parseClaims(token).getSubject();
    }

    public String getJtiFromToken(String token) {
        return parseClaims(token).getId();
    }

    public Date getExpirationFromToken(String token) {
        return parseClaims(token).getExpiration();
    }

    public long getTokenVersionFromToken(String token) {
        Object tv = parseClaims(token).get("tv");
        return tv == null ? 0L : ((Number) tv).longValue();
    }

    private Claims parseClaims(String token) {
        return Jwts.parserBuilder().setSigningKey(key).build().parseClaimsJws(token).getBody();
    }
}
