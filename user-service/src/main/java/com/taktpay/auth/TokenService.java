package com.taktpay.auth;

import com.taktpay.common.web.ApiException;
import com.taktpay.user.User;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the two kinds of token.
 *
 * <ul>
 *   <li>The access token is a signed JWT. Services check it without a database, which is fast, but it can't
 *       be taken back. That is why it only lives 15 minutes.
 *   <li>The refresh token is a random string stored here. It gets a new access token and can be revoked.
 * </ul>
 */
@Service
class TokenService {

    private final JwtEncoder jwtEncoder;
    private final RefreshTokenRepository refreshTokens;
    private final Duration accessLifetime;
    private final Duration refreshLifetime;
    private final SecureRandom random = new SecureRandom();

    TokenService(JwtEncoder jwtEncoder, RefreshTokenRepository refreshTokens,
                 @Value("${taktpay.jwt.access-token-lifetime}") Duration accessLifetime,
                 @Value("${taktpay.jwt.refresh-token-lifetime}") Duration refreshLifetime) {
        this.jwtEncoder = jwtEncoder;
        this.refreshTokens = refreshTokens;
        this.accessLifetime = accessLifetime;
        this.refreshLifetime = refreshLifetime;
    }

    Duration getAccessLifetime() {
        return accessLifetime;
    }

    String createAccessToken(User user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("taktpay")
                .subject(user.getId().toString())
                .claim("handle", user.getHandle())
                .issuedAt(now)
                .expiresAt(now.plus(accessLifetime))
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    @Transactional
    public String createRefreshToken(UUID userId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        refreshTokens.save(new RefreshToken(userId, hash(token), refreshLifetime));
        return token;
    }

    /**
     * Uses up a refresh token and returns its owner. Each token works once. If a used token comes back,
     * either the user or a thief holds a stolen copy. We can't tell which, so every session ends.
     */
    // Without noRollbackFor, throwing the error would also undo the revocation.
    @Transactional(noRollbackFor = ApiException.class)
    public UUID useRefreshToken(String token) {
        RefreshToken stored = refreshTokens.findByTokenHash(hash(token)).orElseThrow(this::invalid);
        if (stored.isRevoked()) {
            refreshTokens.revokeAllOf(stored.getUserId());
            throw invalid();
        }
        if (stored.isExpired()) {
            throw invalid();
        }
        stored.revoke();
        return stored.getUserId();
    }

    @Transactional
    public void revokeRefreshToken(String token) {
        refreshTokens.findByTokenHash(hash(token)).ifPresent(RefreshToken::revoke);
    }

    private ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Please log in again");
    }

    /** SHA-256 is enough here, because the token is 256 random bits. Passwords need slow BCrypt instead. */
    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM has SHA-256
        }
    }
}
