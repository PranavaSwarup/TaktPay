package com.taktpay.common.outbox;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Carries the trace id across the outbox. A request thread saves the event and a background thread sends
 * it, so without this the trace would break in the middle.
 */
@Component
class TraceContext {

    private static final String HEADER = "traceparent"; // W3C standard header name

    private final Tracer tracer;
    private final Propagator propagator;

    TraceContext(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The active trace as text, or null when there is none. */
    String current() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        propagator.inject(span.context(), headers, Map::put);
        return headers.get(HEADER);
    }

    /** Runs the action as a continuation of the saved trace. */
    void continueFrom(String traceparent, Runnable action) {
        if (traceparent == null) {
            action.run();
            return;
        }
        Span span = propagator.extract(Map.of(HEADER, traceparent), Map::get).name("outbox relay").start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            action.run();
        } finally {
            span.end();
        }
    }
}
