package com.taktpay.common.web;

import org.springframework.http.HttpStatus;

/** Throw this anywhere in a request to send the client a clean error. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    /** @param code short machine-readable name, such as "INSUFFICIENT_FUNDS" */
    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
