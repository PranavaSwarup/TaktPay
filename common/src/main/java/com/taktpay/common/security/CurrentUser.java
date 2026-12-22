package com.taktpay.common.security;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/** Reads who is calling from the verified token. Never take a user id from the request body. */
public record CurrentUser(UUID id, String handle) {

    public static CurrentUser from(Jwt jwt) {
        return new CurrentUser(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("handle"));
    }
}
