package com.yasirkhan.sa.service;

import com.yasirkhan.sa.config.JwtProperties;
import com.yasirkhan.sa.dto.AuthResponse;
import com.yasirkhan.sa.dto.LoginRequest;
import com.yasirkhan.sa.dto.LogoutRequest;
import com.yasirkhan.sa.dto.RefreshTokenRequest;
import com.yasirkhan.sa.dto.RegisterRequest;
import com.yasirkhan.sa.dto.UserResponse;
import com.yasirkhan.sa.entity.RefreshToken;
import com.yasirkhan.sa.entity.User;
import com.yasirkhan.sa.exception.BadRequestException;
import com.yasirkhan.sa.exception.ConflictException;
import com.yasirkhan.sa.exception.UnauthorizedException;
import com.yasirkhan.sa.repository.RefreshTokenRepository;
import com.yasirkhan.sa.repository.UserRepository;
import com.yasirkhan.sa.security.JwtService;
import com.yasirkhan.sa.security.TokenHashingService;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final int DEFAULT_TARGET_SLEEP_MINUTES = 480;
    private static final String DEFAULT_TIMEZONE = "UTC";

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final TokenHashingService tokenHashingService;

    public AuthService(
        UserRepository userRepository,
        RefreshTokenRepository refreshTokenRepository,
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        JwtProperties jwtProperties,
        TokenHashingService tokenHashingService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.jwtProperties = jwtProperties;
        this.tokenHashingService = tokenHashingService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("An account with this email already exists.");
        }

        String timezone = (request.timezone() == null || request.timezone().isBlank())
            ? DEFAULT_TIMEZONE
            : validateTimezone(request.timezone().trim());

        int targetSleepMinutes = request.targetSleepMinutes() == null
            ? DEFAULT_TARGET_SLEEP_MINUTES
            : request.targetSleepMinutes();

        User user = User.builder()
            .name(request.name().trim())
            .email(normalizedEmail)
            .passwordHash(passwordEncoder.encode(request.password()))
            .targetSleepMinutes(targetSleepMinutes)
            .timezone(timezone)
            .build();

        User savedUser = userRepository.saveAndFlush(user);
        return issueTokenPair(savedUser);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
            .orElseThrow(() -> new UnauthorizedException("Invalid email or password."));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid email or password.");
        }

        return issueTokenPair(user);
    }

    @Transactional
    public AuthResponse refresh(RefreshTokenRequest request) {
        String tokenHash = tokenHashingService.sha256Hex(request.refreshToken());
        RefreshToken stored = refreshTokenRepository.findByTokenHash(tokenHash)
            .orElseThrow(() -> new UnauthorizedException("Invalid refresh token."));

        Instant now = Instant.now();
        if (stored.getRevokedAt() != null) {
            throw new UnauthorizedException("Refresh token has been revoked.");
        }
        if (!stored.getExpiresAt().isAfter(now)) {
            throw new UnauthorizedException("Refresh token has expired.");
        }

        stored.setRevokedAt(now);
        refreshTokenRepository.saveAndFlush(stored);

        return issueTokenPair(stored.getUser());
    }

    @Transactional
    public void logout(Long authenticatedUserId, LogoutRequest request) {
        Instant now = Instant.now();
        if (request == null || request.refreshToken() == null || request.refreshToken().isBlank()) {
            refreshTokenRepository.revokeAllActiveByUserId(authenticatedUserId, now);
            return;
        }

        String tokenHash = tokenHashingService.sha256Hex(request.refreshToken());
        refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(stored -> {
            if (stored.getUser().getId().equals(authenticatedUserId) && stored.getRevokedAt() == null) {
                stored.setRevokedAt(now);
                refreshTokenRepository.saveAndFlush(stored);
            }
        });
    }

    static String validateTimezone(String timezone) {
        try {
            return ZoneId.of(timezone).getId();
        } catch (DateTimeException ex) {
            throw new BadRequestException("Invalid timezone: " + timezone);
        }
    }

    private AuthResponse issueTokenPair(User user) {
        String accessToken = jwtService.generateAccessToken(user.getId(), user.getEmail());
        String rawRefreshToken = tokenHashingService.generateOpaqueToken();
        String refreshTokenHash = tokenHashingService.sha256Hex(rawRefreshToken);

        RefreshToken refreshToken = RefreshToken.builder()
            .user(user)
            .tokenHash(refreshTokenHash)
            .expiresAt(Instant.now().plusMillis(jwtProperties.getRefreshExpirationMs()))
            .build();
        refreshTokenRepository.saveAndFlush(refreshToken);

        return new AuthResponse(
            accessToken,
            rawRefreshToken,
            "Bearer",
            jwtService.getAccessExpirationSeconds(),
            UserResponse.from(user)
        );
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
