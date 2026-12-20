package io.github.abiodundotdev.pricing;

/** How often instalments fall due. Daily and weekly are common for mobile and pay-as-you-go lending. */
public enum Frequency {
    DAILY(365), WEEKLY(52), FORTNIGHTLY(26), MONTHLY(12);

    public final int perYear;

    Frequency(int perYear) { this.perYear = perYear; }
}
