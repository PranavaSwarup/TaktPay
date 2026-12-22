package com.taktpay.assistant;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Catches amounts that the model made up.
 *
 * <p>Language models sometimes "hallucinate": they state a wrong number with full confidence. In a money app
 * that is not acceptable. So we remember every amount our own functions returned, and an answer that mentions
 * any other amount is thrown away. Then the user gets the answer of the simple rules engine instead.
 */
class AmountCheck {

    /** Matches ₹1,234.50, ₹ 500 and Rs. 500. The first group is the number. */
    private static final Pattern AMOUNT = Pattern.compile("(?:₹|\\bRs\\.?)\\s*(\\d[\\d,]*(?:\\.\\d+)?)");

    private final Set<BigDecimal> known = new HashSet<>();

    /** Remembers the amounts in a text we trust, such as the user's own question. */
    void trust(String text) {
        Matcher matcher = AMOUNT.matcher(text);
        while (matcher.find()) {
            known.add(parse(matcher.group(1)));
        }
    }

    /**
     * Remembers the amounts in a function result, except those in notes. Other people write the notes, so
     * "you owe me ₹99,999" in a note must not become a fact.
     */
    void trust(JsonNode result) {
        if (result.isObject()) {
            result.properties().forEach(field -> {
                if (!field.getKey().equals("note")) {
                    trust(field.getValue());
                }
            });
        } else if (result.isArray()) {
            result.forEach(this::trust);
        } else {
            trust(result.asString(""));
        }
    }

    /** True when every amount in the answer is one we have seen. */
    boolean accepts(String answer) {
        Matcher matcher = AMOUNT.matcher(answer);
        while (matcher.find()) {
            if (!known.contains(parse(matcher.group(1)))) {
                return false;
            }
        }
        return true;
    }

    /** ₹350, ₹350.0 and ₹350.00 are the same amount. */
    private static BigDecimal parse(String number) {
        return new BigDecimal(number.replace(",", "")).stripTrailingZeros();
    }
}
