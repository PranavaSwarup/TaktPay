package com.taktpay.payment.settlement;

import com.taktpay.payment.bank.BankOperation;
import java.util.List;
import java.util.UUID;

/** One line of the bank's file: the bank moved this much money for this payment of ours. */
record SettlementLine(String bankTxId, UUID reference, BankOperation.Kind kind, long amountPaise, Status status) {

    /** REVERSED means the money moved and was taken back again. */
    enum Status { SETTLED, REVERSED }

    private static final String HEADER = "bank_tx_id,reference,kind,amount_paise,status";

    /**
     * Strict on purpose. If the file looks different from what we agreed on, guessing could match the wrong
     * numbers, so we stop and a person has a look.
     */
    static List<SettlementLine> parseFile(String csv) {
        List<String> rows = csv.lines().toList();
        if (rows.isEmpty() || !rows.getFirst().equals(HEADER)) {
            throw new IllegalArgumentException("The settlement file must start with: " + HEADER);
        }
        return rows.stream().skip(1).map(SettlementLine::parse).toList();
    }

    private static SettlementLine parse(String row) {
        String[] columns = row.split(",", -1);
        if (columns.length != 5) {
            throw new IllegalArgumentException("Expected 5 columns: " + row);
        }
        return new SettlementLine(columns[0], UUID.fromString(columns[1]), BankOperation.Kind.valueOf(columns[2]),
                Long.parseLong(columns[3]), Status.valueOf(columns[4]));
    }
}
