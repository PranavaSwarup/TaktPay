package com.taktpay.common.events;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * The JSON wrapper around every event on Kafka.
 *
 * @param id   unique per event. Consumers use it to ignore duplicates.
 * @param type the simple class name of the {@link Event}, such as "TransferCompleted"
 */
public record EventEnvelope(UUID id, String type, Instant occurredAt, JsonNode payload) {}
