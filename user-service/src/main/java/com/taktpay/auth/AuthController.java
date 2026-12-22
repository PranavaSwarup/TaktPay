package com.taktpay.auth;

import com.taktpay.user.User;
import com.taktpay.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
class AuthController {

    record RegisterRequest(
            @NotBlank @Pattern(regexp = "[a-z0-9_]{3,20}",
                    message = "must be 3 to 20 lowercase letters, digits or underscores") String handle,
            @NotBlank @Size(max = 80) String fullName,
            // BCrypt ignores everything after 72 bytes, so longer passwords are refused.
            @NotBlank @Pattern(regexp = "[ -~]{8,72}",
                    message = "must be 8 to 72 characters, without accents or emoji") String password) {}

    record LoginRequest(@NotBlank String handle, @NotBlank @Size(max = 72) String password) {}

    record RefreshRequest(@NotBlank String refreshToken) {}

    record UserView(UUID id, String handle, String fullName) {}

    record AuthResponse(String accessToken, String refreshToken, long expiresInSeconds, UserView user) {}

    private final AuthService auth;
    private final TokenService tokens;
    private final UserRepository users;

    AuthController(AuthService auth, TokenService tokens, UserRepository users) {
        this.auth = auth;
        this.tokens = tokens;
        this.users = users;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return issueTokens(auth.register(request.handle(), request.fullName(), request.password()));
    }

    @PostMapping("/login")
    AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return issueTokens(auth.login(request.handle(), request.password()));
    }

    @PostMapping("/refresh")
    AuthResponse refresh(@Valid @RequestBody RefreshRequest request) {
        UUID userId = tokens.useRefreshToken(request.refreshToken());
        return issueTokens(users.findById(userId).orElseThrow());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@Valid @RequestBody RefreshRequest request) {
        tokens.revokeRefreshToken(request.refreshToken());
    }

    private AuthResponse issueTokens(User user) {
        return new AuthResponse(
                tokens.createAccessToken(user),
                tokens.createRefreshToken(user.getId()),
                tokens.getAccessLifetime().toSeconds(),
                new UserView(user.getId(), user.getHandle(), user.getFullName()));
    }
}
