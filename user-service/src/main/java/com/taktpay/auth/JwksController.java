package com.taktpay.auth;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Publishes the public key (JWKS = JSON Web Key Set), so other services can check our tokens. */
@RestController
class JwksController {

    private final JWKSet publicKeys;

    JwksController(RSAKey signingKey) {
        this.publicKeys = new JWKSet(signingKey.toPublicJWK());
    }

    @GetMapping("/.well-known/jwks.json")
    Map<String, Object> keys() {
        return publicKeys.toJSONObject();
    }
}
