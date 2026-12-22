package com.yu.omitless.auth.jwt;

import com.yu.omitless.auth.properties.JwtProperties;
import com.yu.omitless.common.model.UserPrincipal;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * 使用 HS256 签发并校验 JWT
 *
 * @author elonlo
 * @since 0.1.0
 */
public class JwtTokenProvider {

    private final JwtProperties properties;
    /**
     * 由密钥字符串按 UTF-8 编码构建的签名与验签密钥
     */
    private final SecretKey key;

    public JwtTokenProvider(JwtProperties properties, String secret) {
        this.properties = properties;
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 签发包含用户 ID 和用户名的 JWT, 有效期取自配置
     */
    public String generate(UserPrincipal principal) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .issuer(properties.getIssuer())
                .subject(String.valueOf(principal.getUserId()))
                .claim("username", principal.getUsername())
                .issuedAt(new Date(now))
                .expiration(new Date(now + properties.getExpireMillis()))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 校验签名、有效期和签发方后返回令牌声明, 校验失败抛出异常
     */
    public Claims parse(String token) {
        return Jwts.parser().verifyWith(key).requireIssuer(properties.getIssuer()).build()
                .parseSignedClaims(token).getPayload();
    }

    /**
     * 校验 JWT 并还原用户身份, 不查询数据库
     */
    public UserPrincipal parsePrincipal(String token) {
        Claims claims = parse(token);
        long userId = Long.parseLong(claims.getSubject());
        return new UserPrincipal(userId, claims.get("username", String.class));
    }
}
