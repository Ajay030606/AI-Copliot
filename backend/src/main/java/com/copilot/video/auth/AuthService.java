package com.copilot.video.auth;

import com.copilot.video.auth.AuthDtos.*;
import com.copilot.video.common.ApiException;
import com.copilot.video.security.JwtService;
import com.copilot.video.security.LoginAttemptService;
import com.copilot.video.user.User;
import com.copilot.video.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final LoginAttemptService attempts;

    @Transactional
    public AuthResponse register(RegisterRequest req) {
        String email = normalize(req.email());
        if (users.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "An account with this email already exists");
        }
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(encoder.encode(req.password()));
        user.setDisplayName(req.displayName().trim());
        return toAuth(users.save(user));
    }

    public AuthResponse login(LoginRequest req) {
        String email = normalize(req.email());
        if (attempts.isLocked(email)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many failed attempts. Try again in 15 minutes.");
        }
        User user = users.findByEmail(email)
                .filter(u -> encoder.matches(req.password(), u.getPasswordHash()))
                .orElse(null);
        if (user == null) {
            attempts.recordFailure(email);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        attempts.reset(email);
        return toAuth(user);
    }

    public UserResponse me(UUID userId) {
        return users.findById(userId).map(AuthService::toUser)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Account no longer exists"));
    }

    private AuthResponse toAuth(User u) {
        return new AuthResponse(jwt.createAccessToken(u.getId(), u.getEmail()), toUser(u));
    }

    private static UserResponse toUser(User u) {
        return new UserResponse(u.getId(), u.getEmail(), u.getDisplayName());
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
