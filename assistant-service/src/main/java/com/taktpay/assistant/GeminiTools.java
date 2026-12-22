package com.taktpay.assistant;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The functions Gemini may ask us to run. All of them only read.
 *
 * <p>None has a "user id" parameter. We pass the id from the verified JWT ourselves, so even a tricked
 * model has no way to ask for another person's data.
 */
@Component
class GeminiTools {

    private static final int DEFAULT_DAYS = 30;

    /** What we send to Gemini, so that it knows which functions exist. Parameters use JSON Schema. */
    static final List<Map<String, Object>> DECLARATIONS = List.of(
            declare("get_spending_summary",
                    "Totals for the current user: sent to people, received, added from bank, withdrawn, "
                            + "and the top recipients.",
                    Map.of("days", integer("How many days to look back. Default 30, maximum 365."))),
            declare("list_transactions",
                    "Individual transactions of the current user, newest first by default.",
                    Map.of("days", integer("How many days to look back. Default 30, maximum 365."),
                            "limit", integer("How many to return. Default 10, maximum 50."),
                            "person", Map.of("type", "string",
                                    "description", "Only transactions with this handle, without the @."),
                            "largest_first", Map.of("type", "boolean",
                                    "description", "Sort by amount instead of date."))));

    private final TransactionHistory history;
    private final JsonMapper json;

    GeminiTools(TransactionHistory history, JsonMapper json) {
        this.history = history;
        this.json = json;
    }

    /** Runs one function and returns its result as JSON text. */
    String run(UUID userId, String name, JsonNode arguments) {
        int days = arguments.path("days").asInt(DEFAULT_DAYS);
        Object result = switch (name) {
            case "get_spending_summary" -> history.summarize(userId, days);
            case "list_transactions" -> history.list(userId, days,
                    arguments.path("limit").asInt(10),
                    arguments.hasNonNull("person") ? arguments.get("person").asString().replace("@", "") : null,
                    arguments.path("largest_first").asBoolean(false));
            // Tell the model instead of failing, so that it can correct itself.
            default -> Map.of("error", "There is no function called " + name);
        };
        return json.writeValueAsString(result);
    }

    private static Map<String, Object> declare(String name, String description, Map<String, Object> properties) {
        return Map.of("type", "function", "name", name, "description", description,
                "parameters", Map.of("type", "object", "properties", properties));
    }

    private static Map<String, Object> integer(String description) {
        return Map.of("type", "integer", "description", description);
    }
}
