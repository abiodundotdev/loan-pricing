package io.github.abiodundotdev.pricing;

import java.math.BigDecimal;

/**
 * A loan offer as a lender advertises it.
 * rate: the nominal annual rate as a fraction (0.24 = 24%).
 * upfrontFee: deducted from the amount paid out (arrangement or processing fee).
 * feePerInstalment: added to every instalment (service or maintenance fee).
 */
public record LoanTerms(String name, BigDecimal principal, BigDecimal rate, int instalments, Frequency frequency, Method method,
                        BigDecimal upfrontFee, BigDecimal feePerInstalment) {
    public enum Method { REDUCING, FLAT }

    public LoanTerms {
        if (principal == null || principal.signum() <= 0) throw new IllegalArgumentException("principal must be positive");
        if (rate == null || rate.signum() < 0) throw new IllegalArgumentException("rate cannot be negative");
        if (instalments < 1 || instalments > 3650) throw new IllegalArgumentException("instalments must be 1 to 3650");
        if (frequency == null) frequency = Frequency.MONTHLY;
        if (method == null) method = Method.REDUCING;
        if (upfrontFee == null) upfrontFee = BigDecimal.ZERO;
        if (feePerInstalment == null) feePerInstalment = BigDecimal.ZERO;
        if (upfrontFee.compareTo(principal) >= 0) throw new IllegalArgumentException("upfront fee must be below the principal");
        if (name == null) name = "offer";
    }
}
