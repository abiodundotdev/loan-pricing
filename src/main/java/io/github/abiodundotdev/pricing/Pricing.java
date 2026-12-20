package io.github.abiodundotdev.pricing;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Schedules and true cost of credit. Money is BigDecimal at 2 places; only the rate solver uses double. */
public final class Pricing {
    private Pricing() {}

    public record Row(int number, BigDecimal payment, BigDecimal principal, BigDecimal interest, BigDecimal fee, BigDecimal balance) {}

    public record Quote(String name, BigDecimal principal, BigDecimal amountReceived, BigDecimal instalment, int instalments, Frequency frequency,
                        BigDecimal totalRepaid, BigDecimal costOfCredit, BigDecimal nominalRate, BigDecimal apr, BigDecimal effectiveAnnualRate) {}

    private static BigDecimal money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_EVEN); }

    public static List<Row> schedule(LoanTerms t) {
        var rows = new ArrayList<Row>();
        var periodic = t.rate().divide(BigDecimal.valueOf(t.frequency().perYear), MathContext.DECIMAL64);
        var balance = t.principal();
        if (t.method() == LoanTerms.Method.FLAT) {
            var interest = money(t.principal().multiply(periodic));
            var principalPart = money(t.principal().divide(BigDecimal.valueOf(t.instalments()), MathContext.DECIMAL64));
            for (int n = 1; n <= t.instalments(); n++) {
                var p = n == t.instalments() ? balance : principalPart;
                balance = balance.subtract(p);
                rows.add(new Row(n, money(p.add(interest).add(t.feePerInstalment())), money(p), interest, money(t.feePerInstalment()), money(balance)));
            }
            return rows;
        }
        var payment = periodic.signum() == 0 ? money(t.principal().divide(BigDecimal.valueOf(t.instalments()), MathContext.DECIMAL64))
                : money(t.principal().multiply(periodic).divide(BigDecimal.ONE.subtract(BigDecimal.ONE.add(periodic).pow(-t.instalments(), MathContext.DECIMAL64)), MathContext.DECIMAL64));
        for (int n = 1; n <= t.instalments(); n++) {
            var interest = money(balance.multiply(periodic));
            var p = n == t.instalments() ? balance : payment.subtract(interest);
            balance = balance.subtract(p);
            rows.add(new Row(n, money(p.add(interest).add(t.feePerInstalment())), money(p), interest, money(t.feePerInstalment()), money(balance)));
        }
        return rows;
    }

    /**
     * Prices an offer. The APR is the annualised internal rate of return of what the borrower actually receives
     * (principal less upfront fees) against everything they pay back, fees included. That is why a "24% flat" loan with
     * fees costs far more than 24%.
     */
    public static Quote quote(LoanTerms t) {
        var rows = schedule(t);
        var received = t.principal().subtract(t.upfrontFee());
        var flows = new double[rows.size() + 1];
        flows[0] = received.doubleValue();
        for (int i = 0; i < rows.size(); i++) flows[i + 1] = -rows.get(i).payment().doubleValue();
        var periodicIrr = irr(flows);
        var perYear = t.frequency().perYear;
        var total = rows.stream().map(Row::payment).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Quote(t.name(), money(t.principal()), money(received), rows.get(0).payment(), rows.size(), t.frequency(), money(total),
                money(total.subtract(received)), t.rate(),
                BigDecimal.valueOf(periodicIrr * perYear).setScale(4, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(Math.pow(1 + periodicIrr, perYear) - 1).setScale(4, RoundingMode.HALF_EVEN));
    }

    /** Periodic IRR: Newton-Raphson from a sensible start, falling back to bisection if it does not converge. */
    static double irr(double[] flows) {
        double r = 0.01;
        for (int i = 0; i < 100; i++) {
            double npv = 0, d = 0;
            for (int t = 0; t < flows.length; t++) {
                npv += flows[t] / Math.pow(1 + r, t);
                d -= t * flows[t] / Math.pow(1 + r, t + 1);
            }
            if (Math.abs(npv) < 1e-9) return r;
            if (d == 0 || Double.isNaN(d)) break;
            var next = r - npv / d;
            if (next <= -0.99 || Double.isNaN(next)) break;
            if (Math.abs(next - r) < 1e-12) return next;
            r = next;
        }
        double lo = 0, hi = 10;
        for (int i = 0; i < 300; i++) {
            double mid = (lo + hi) / 2, npv = 0;
            for (int t = 0; t < flows.length; t++) npv += flows[t] / Math.pow(1 + mid, t);
            if (npv > 0) lo = mid; else hi = mid;
        }
        return (lo + hi) / 2;
    }
}
