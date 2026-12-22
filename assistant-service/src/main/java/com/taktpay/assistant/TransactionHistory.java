package com.taktpay.assistant;

import com.taktpay.assistant.Transaction.Direction;
import com.taktpay.assistant.Transaction.Kind;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * The questions the assistant can ask about a user's history. Both engines use it.
 *
 * <p>The sums are done here in Java and not by the language model, because models make arithmetic mistakes.
 */
@Service
class TransactionHistory {

    private static final int MAX_DAYS = 365;
    private static final int MAX_LIMIT = 50;

    private final TransactionRepository transactions;

    TransactionHistory(TransactionRepository transactions) {
        this.transactions = transactions;
    }

    /** "Spent" means sent to people. Withdrawals are separate, because that money is still the user's. */
    record Summary(int days, String spent, int paymentsMade, String received, String addedFromBank,
                   String withdrawnToBank, List<PersonTotal> topRecipients) {}

    record PersonTotal(String handle, String total) {}

    record Entry(String date, String kind, String direction, String person, String amount, String note) {}

    Summary summarize(UUID userId, int days) {
        List<Transaction> recent = load(userId, days);
        List<Transaction> payments = recent.stream().filter(is(Kind.TRANSFER, Direction.OUT)).toList();

        Map<String, Long> totalPerPerson = payments.stream().collect(Collectors.groupingBy(
                Transaction::getCounterparty, Collectors.summingLong(Transaction::getAmountPaise)));
        List<PersonTotal> topRecipients = totalPerPerson.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5)
                .map(entry -> new PersonTotal("@" + entry.getKey(), Rupees.format(entry.getValue())))
                .toList();

        return new Summary(clampDays(days),
                total(payments, t -> true),
                payments.size(),
                total(recent, is(Kind.TRANSFER, Direction.IN)),
                total(recent, is(Kind.TOP_UP, Direction.IN)),
                total(recent, is(Kind.WITHDRAWAL, Direction.OUT)),
                topRecipients);
    }

    /** @param person only transactions with this handle, or null for everyone */
    List<Entry> list(UUID userId, int days, int limit, String person, boolean largestFirst) {
        // The rows arrive newest first, so that order needs no extra sorting.
        List<Transaction> found = load(userId, days).stream()
                .filter(t -> person == null || person.equalsIgnoreCase(t.getCounterparty()))
                .toList();
        if (largestFirst) {
            found = found.stream()
                    .sorted(Comparator.comparingLong(Transaction::getAmountPaise).reversed())
                    .toList();
        }
        return found.stream()
                .limit(Math.clamp(limit, 1, MAX_LIMIT))
                .map(t -> new Entry(t.getOccurredAt().toString().substring(0, 10), t.getKind().name(),
                        t.getDirection().name(), t.getCounterparty() == null ? null : "@" + t.getCounterparty(),
                        Rupees.format(t.getAmountPaise()), t.getNote()))
                .toList();
    }

    private List<Transaction> load(UUID userId, int days) {
        Instant after = Instant.now().minus(Duration.ofDays(clampDays(days)));
        return transactions.findByUserIdAndOccurredAtAfterOrderByOccurredAtDesc(userId, after);
    }

    private static int clampDays(int days) {
        return Math.clamp(days, 1, MAX_DAYS);
    }

    private static Predicate<Transaction> is(Kind kind, Direction direction) {
        return t -> t.getKind() == kind && t.getDirection() == direction;
    }

    private static String total(List<Transaction> all, Predicate<Transaction> filter) {
        return Rupees.format(all.stream().filter(filter).mapToLong(Transaction::getAmountPaise).sum());
    }
}
