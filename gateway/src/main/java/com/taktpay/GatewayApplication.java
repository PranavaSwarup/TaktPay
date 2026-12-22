package com.taktpay;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The single entrance to TaktPay. It serves the dashboard, checks tokens, limits request rates and forwards
 * each request to the right service. The routes are in application.yml.
 *
 * <p>It uses WebFlux, which handles many waiting requests with few threads. That suits a service that mostly
 * waits for others. {@code Mono<T>} is WebFlux's "one T, later", like a Future.
 */
@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
