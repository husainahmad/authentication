package com.harmoni.auth.component;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.io.Decoders;
import com.harmoni.auth.domain.model.Role;
import com.harmoni.auth.web.dto.AssignmentDto;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Utility class for generating, parsing, and validating JSON Web Tokens (JWT) used for authentication.
 * <p>
 * It uses HMAC SHA encryption and supports embedding user roles as claims.
 * </p>
 */
@Getter
@Component
public class JwtUtil {

    private static final long EXPIRATION_TIME = 86400000; // 1 day (fallback)
    private static final long REFRESH_EXPIRATION_TIME = 604800000; // 7 days (fallback)

    @Value("${harmoni.auth.jwt.secret}")
    private String secretKey;

    @Value("${harmoni.auth.jwt.expired.time}")
    private long expiredTime;

    @Value("${harmoni.auth.jwt.refresh.expired.time}")
    private long refreshExpiredTime;

    /**
     * Generates a signed JWT token containing the user id, username and user roles.
     *
     * @param userId      the user id to include as a claim
     * @param username    the username to include in the token subject
     * @param roles       the list of roles associated with the user
     * @param permissions the flattened permission names granted to the user
     * @param scopes      the scoped role assignments granted to the user
     * @return a signed JWT token as a String
     */
    public String generateToken(Integer userId, String username, List<Role> roles,
                                Set<String> permissions, List<AssignmentDto> scopes) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(username)
                .issuedAt(Date.from(now))
                .claim("userId", userId)
                .claim("roles", compactRoles(roles))
                .claim("permissions", permissions)
                .claim("scopes", scopes)
                .expiration(Date.from(now.plusMillis(expiredTime)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secretKey)))
                .compact();
    }

    /**
     * Reduces each role to the fields the gateway and filters actually consume.
     * Serialising the full Role objects also serialised their permission sets,
     * which made the access token grow with every permission added and could
     * push ordinary API calls past the server's request-header limit.
     */
    private static List<Map<String, String>> compactRoles(List<Role> roles) {
        if (roles == null) {
            return List.of();
        }
        return roles.stream()
                .filter(Objects::nonNull)
                .map(role -> {
                    Map<String, String> compact = new LinkedHashMap<>();
                    if (role.getName() != null) {
                        compact.put("name", role.getName());
                    }
                    if (role.getCode() != null) {
                        compact.put("code", role.getCode());
                    }
                    if (role.getScopeType() != null) {
                        compact.put("scopeType", role.getScopeType());
                    }
                    return compact;
                })
                .toList();
    }

    /**
     * Generates a refresh token for the user.
     *
     * @param username the username to include in the token subject
     * @return a signed refresh token as a String
     */
    public String generateRefreshToken(String username) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(username)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(refreshExpiredTime)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secretKey)))
                .compact();
    }

    /**
     * Extracts the username from a JWT token.
     *
     * @param token the JWT token
     * @return the subject (username) from the token
     */
    public String extractUsername(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secretKey)))
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getSubject();
    }

    /**
     * Extracts the user id from a JWT token.
     *
     * @param token the JWT token
     * @return the user id stored in the "userId" claim
     */
    public Integer extractUserId(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secretKey)))
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .get("userId", Integer.class);
    }

    /**
     * Validates the token by checking the username match and expiration time.
     *
     * @param token    the JWT token to validate
     * @param username the expected username
     * @return {@code true} if the token is valid, otherwise {@code false}
     */
    public boolean validateToken(String token, String username) {
        return extractUsername(token).equals(username) && !isTokenExpired(token);
    }

    /**
     * Checks if a JWT token is expired.
     *
     * @param token the JWT token
     * @return {@code true} if expired, {@code false} otherwise
     */
    private boolean isTokenExpired(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(secretKey)))
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getExpiration()
                .before(new Date());
    }
}
