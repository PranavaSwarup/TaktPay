package com.taktpay.assistant;

import com.taktpay.assistant.TransactionHistory.Entry;
import com.taktpay.assistant.TransactionHistory.Summary;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Answers common questions by looking for keywords. Free, instant, and always available. */
@Component
class RulesEngine implements AssistantEngine {

    private static final Pattern HANDLE = Pattern.compile("@([a-z0-9_]{3,20})");
    private static final Pattern NUMBER_OF_DAYS = Pattern.compile("(\\d{1,3}) days?");

    private final TransactionHistory history;

    RulesEngine(TransactionHistory history) {
        this.history = history;
    }

    @Override
    public String name() {
        return "rules";
    }

    @Override
    public String answer(UUID userId, String question) {
        String text = question.toLowerCase(Locale.ROOT);
        int days = daysIn(text);

        Matcher handle = HANDLE.matcher(text);
        if (handle.find()) {
            return describe("Your latest transactions with @" + handle.group(1),
                    history.list(userId, days, 5, handle.group(1), false), days);
        }
        if (containsAny(text, "largest", "biggest", "highest")) {
            return describe("Your largest transactions", history.list(userId, days, 5, null, true), days);
        }
        if (containsAny(text, "recent", "latest", "history", "transactions")) {
            return describe("Your latest transactions", history.list(userId, days, 5, null, false), days);
        }
        if (containsAny(text, "spend", "spent", "sent", "send", "summary", "received", "how much", "who")) {
            return describe(history.summarize(userId, days));
        }
        return "I can answer questions about your transactions. Try \"How much did I spend this week?\", "
                + "\"What were my biggest payments?\" or \"Show my transactions with @alice\".";
    }

    private static int daysIn(String text) {
        Matcher number = NUMBER_OF_DAYS.matcher(text);
        if (number.find()) {
            return Integer.parseInt(number.group(1));
        }
        if (containsAny(text, "today", "24 hours")) {
            return 1;
        }
        if (text.contains("week")) {
            return 7;
        }
        return text.contains("year") ? 365 : 30;
    }

    private static boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static String describe(Summary s) {
        String answer = "In the last " + period(s.days()) + " you sent " + s.spent() + " in "
                + s.paymentsMade() + (s.paymentsMade() == 1 ? " payment" : " payments")
                + " and received " + s.received() + ".";
        if (!s.topRecipients().isEmpty()) {
            answer += " You sent the most to " + s.topRecipients().getFirst().handle() + " ("
                    + s.topRecipients().getFirst().total() + ").";
        }
        return answer;
    }

    private static String describe(String title, List<Entry> entries, int days) {
        if (entries.isEmpty()) {
            return "I found no matching transactions in the last " + period(days) + ".";
        }
        return title + ":\n" + entries.stream()
                .map(RulesEngine::describe)
                .collect(Collectors.joining("\n"));
    }

    private static String describe(Entry e) {
        String what = switch (e.kind()) {
            case "TOP_UP" -> "added from bank";
            case "WITHDRAWAL" -> "withdrawn to bank";
            default -> (e.direction().equals("OUT") ? "sent to " : "received from ") + e.person();
        };
        return "- " + e.date() + ": " + e.amount() + " " + what;
    }

    private static String period(int days) {
        return days == 1 ? "day" : days + " days";
    }
}
