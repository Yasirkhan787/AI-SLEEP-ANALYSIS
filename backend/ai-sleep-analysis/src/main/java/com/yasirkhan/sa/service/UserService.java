package com.yasirkhan.sa.service;

import com.yasirkhan.sa.dto.ChangePasswordRequest;
import com.yasirkhan.sa.dto.UpdateProfileRequest;
import com.yasirkhan.sa.dto.UserResponse;
import com.yasirkhan.sa.entity.User;
import com.yasirkhan.sa.exception.ResourceNotFoundException;
import com.yasirkhan.sa.exception.UnauthorizedException;
import com.yasirkhan.sa.repository.RefreshTokenRepository;
import com.yasirkhan.sa.repository.UserRepository;
import java.time.Instant;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(
        UserRepository userRepository,
        RefreshTokenRepository refreshTokenRepository,
        PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public UserResponse getProfile(Long userId) {
        return UserResponse.from(findUser(userId));
    }

    @Transactional
    public UserResponse updateProfile(Long userId, UpdateProfileRequest request) {
        User user = findUser(userId);
        String validTimezone = AuthService.validateTimezone(request.timezone().trim());

        user.setName(request.name().trim());
        user.setTargetSleepMinutes(request.targetSleepMinutes());
        user.setTimezone(validTimezone);

        return UserResponse.from(userRepository.saveAndFlush(user));
    }

    @Transactional
    public void changePassword(Long userId, ChangePasswordRequest request) {
        User user = findUser(userId);
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new UnauthorizedException("Current password is incorrect.");
        }

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        userRepository.saveAndFlush(user);

        refreshTokenRepository.revokeAllActiveByUserId(userId, Instant.now());
    }

    private User findUser(Long userId) {
        return userRepository.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("User not found."));
    }
}
