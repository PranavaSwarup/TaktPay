package com.taktpay.common.events;

import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Converts events to JSON and back. */
@Component
public class EventCodec {

    private static final Map<String, Class<?>> TYPES = Arrays.stream(Event.class.getPermittedSubclasses())
            .collect(Collectors.toMap(Class::getSimpleName, Function.identity()));

    private final JsonMapper json;

    public EventCodec(JsonMapper json) {
        this.json = json;
    }

    public String write(UUID id, Event event) {
        return json.writeValueAsString(new EventEnvelope(
                id, event.getClass().getSimpleName(), Instant.now(), json.valueToTree(event)));
    }

    public EventEnvelope readEnvelope(String message) {
        return json.readValue(message, EventEnvelope.class);
    }

    public Event readEvent(EventEnvelope envelope) {
        Class<?> type = TYPES.get(envelope.type());
        if (type == null) {
            throw new IllegalArgumentException("Unknown event type " + envelope.type());
        }
        return (Event) json.treeToValue(envelope.payload(), type);
    }
}
