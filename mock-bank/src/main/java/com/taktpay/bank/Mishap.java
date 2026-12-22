package com.taktpay.bank;

/** Things that go wrong at real banks. An amount ending in these two digits (in paise) makes one happen. */
enum Mishap {

    /** The bank refuses the charge or payout. */
    DECLINED(99),
    /** The operation works, but the bank never tells the customer. */
    WEBHOOK_LOST(98),
    /** The bank said "succeeded", and later took it back. Only the settlement file shows it. */
    REVERSED_LATER(97),
    /** The settlement file has one rupee less than was agreed. */
    WRONG_AMOUNT_IN_FILE(96),
    /** Finished too close to the end of the day, so it is in the next file instead of this one. */
    ONE_FILE_LATE(95);

    final int lastTwoDigits;

    Mishap(int lastTwoDigits) {
        this.lastTwoDigits = lastTwoDigits;
    }
}
