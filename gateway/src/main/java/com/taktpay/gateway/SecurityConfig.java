package com.taktpay.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;

/** Stops requests without a valid token at the door, before they cost the other services anything. */
@Configuration
class SecurityConfig {

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http) {
        return http
                .csrf(csrf -> csrf.disable()) // CSRF attacks need cookies, and we use a header token
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance()) // no sessions
                .headers(headers -> headers.contentSecurityPolicy(
                        // The browser may only run scripts from this server, which blunts XSS attacks.
                        csp -> csp.policyDirectives("default-src 'self'; img-src 'self' data:; frame-ancestors 'none'")))
                .authorizeExchange(requests -> requests
                        .pathMatchers("/", "/index.html", "/app.js", "/style.css", "/favicon.ico").permitAll()
                        .pathMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                        .pathMatchers("/api/auth/**").permitAll()
                        .pathMatchers("/api/webhooks/**").permitAll() // payment-service checks the bank's signature
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .build();
    }
}
