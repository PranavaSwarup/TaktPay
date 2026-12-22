package com.taktpay.gateway;

import java.net.ConnectException;
import java.net.UnknownHostException;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

/** Answers "503, try again later" when a service is down. The default is a vague "500 Server Error". */
@Component
@Order(-2) // runs before Spring's own error handler, which then writes the response
class ServiceDownHandler implements WebExceptionHandler {

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
        if (error instanceof ConnectException || error instanceof UnknownHostException) {
            return Mono.error(new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "This service is down right now", error));
        }
        return Mono.error(error);
    }
}
