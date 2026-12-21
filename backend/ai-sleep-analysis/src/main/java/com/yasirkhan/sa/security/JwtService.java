package com.yasirkhan.sa.security;

import com.yasirkhan.sa.config.JwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

@Service
public class JwtService {

    private static final String CLAIM_EMAIL = "email";

    private final SecretKey signingKey;
    private final long accessExpirationMs;

    public JwtService(JwtProperties jwtProperties) {
        byte[] keyBytes = Decoders.BASE64.decode(jwtProperties.getSecret());
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.accessExpirationMs = jwtProperties.getAccessExpirationMs();
    }

    public String generateAccessToken(Long userId, String email) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusMillis(accessExpirationMs);
        return Jwts.builder()
            .subject(String.valueOf(userId))
            .claim(CLAIM_EMAIL, email)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiresAt))
            .signWith(signingKey, Jwts.SIG.HS256)
            .compact();
    }

    public AuthenticatedUser parseAccessToken(String token) {
        Claims claims = Jwts.parser()
            .verifyWith(signingKey)
            .build()
            .parseSignedClaims(token)
            .getPayload();

        String subject = claims.getSubject();
        String email = claims.get(CLAIM_EMAIL, String.class);
        if (subject == null || subject.isBlank() || email == null || email.isBlank()) {
            throw new JwtException("JWT is missing required claims.");
        }
        try {
            return new AuthenticatedUser(Long.parseLong(subject), email);
        } catch (NumberFormatException ex) {
            throw new JwtException("JWT subject is not a valid user ID.", ex);
        }
    }

    public boolean isExpiredException(JwtException ex) {
        return ex instanceof ExpiredJwtException;
    }

    public long getAccessExpirationSeconds() {
        return accessExpirationMs / 1000L;
    }
}
