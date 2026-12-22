package com.taktpay.notification;

/** Paise are for computers. People read rupees. */
final class Rupees {

    private Rupees() {
    }

    /**
     * 12345678 becomes "₹1,23,456.78". Java's own formatter groups digits in threes (₹123,456.78), so the
     * Indian grouping is done here: a comma before the last three digits, then one every two digits.
     */
    static String format(long paise) {
        String rupees = Long.toString(paise / 100)
                .replaceAll("(?<=\\d)(?=(\\d\\d)*\\d{3}$)", ",");
        return "₹%s.%02d".formatted(rupees, paise % 100);
    }
}
