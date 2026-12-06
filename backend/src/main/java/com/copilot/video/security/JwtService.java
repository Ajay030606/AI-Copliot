package com.copilot.video.security;

import com.copilot.video.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

@Service
public class JwtService {
    private static final String PURPOSE = "purpose";
    private static final Duration STREAM_TTL = Duration.ofHours(2);

    private final SecretKey key;
    private final Duration accessTtl;

    public JwtService(AppProperties props) {
        this.key = Keys.hmacShaKeyFor(props.jwt().secret().getBytes(StandardCharsets.UTF_8));
        this.accessTtl = Duration.ofMinutes(props.jwt().expirationMinutes());
    }

    public String createAccessToken(UUID userId, String email) {
        return build(userId.toString(), "access", accessTtl, email, null);
    }

    public String createStreamToken(UUID userId, UUID mediaId) {
        return build(userId.toString(), "stream", STREAM_TTL, null, mediaId.toString());
    }

    public Optional<AuthUser> parseAccessToken(String token) {
        return parse(token, "access").map(c -> new AuthUser(UUID.fromString(c.getSubject()), c.get("email", String.class)));
    }

    public boolean isValidStreamToken(String token, UUID mediaId) {
        return parse(token, "stream").map(c -> mediaId.toString().equals(c.get("media", String.class))).orElse(false);
    }

    private String build(String subject, String purpose, Duration ttl, String email, String media) {
        Instant now = Instant.now();
        var builder = Jwts.builder().subject(subject).claim(PURPOSE, purpose)
                .issuedAt(Date.from(now)).expiration(Date.from(now.plus(ttl)));
        if (email != null) builder.claim("email", email);
        if (media != null) builder.claim("media", media);
        return builder.signWith(key).compact();
    }

    private Optional<Claims> parse(String token, String purpose) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            return purpose.equals(claims.get(PURPOSE, String.class)) ? Optional.of(claims) : Optional.empty();
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
