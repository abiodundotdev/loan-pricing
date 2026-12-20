package io.github.abiodundotdev.pricing;

import static org.assertj.core.api.Assertions.*;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PricingTest {
    private static LoanTerms terms(String rate, int n, Frequency f, LoanTerms.Method m, String fee, String perFee) {
        return new LoanTerms("t", new BigDecimal("100000"), new BigDecimal(rate), n, f, m, new BigDecimal(fee), new BigDecimal(perFee));
    }

    @Test
    void reducing_balance_without_fees_has_apr_equal_to_the_nominal_rate() {
        var q = Pricing.quote(terms("0.24", 12, Frequency.MONTHLY, LoanTerms.Method.REDUCING, "0", "0"));
        assertThat(q.instalment()).isEqualByComparingTo("9455.96");
        assertThat(q.apr()).isEqualByComparingTo("0.2400");
        assertThat(q.effectiveAnnualRate()).isEqualByComparingTo("0.2682"); // (1.02)^12 - 1
    }

    @Test
    void schedule_pays_off_exactly_and_principal_sums_to_the_loan() {
        for (var m : LoanTerms.Method.values()) {
            var rows = Pricing.schedule(terms("0.30", 52, Frequency.WEEKLY, m, "0", "0"));
            assertThat(rows.getLast().balance()).isEqualByComparingTo("0");
            assertThat(rows.stream().map(Pricing.Row::principal).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100000");
        }
    }

    @Test
    void flat_rate_costs_almost_double_the_advertised_rate() {
        var q = Pricing.quote(terms("0.24", 12, Frequency.MONTHLY, LoanTerms.Method.FLAT, "0", "0"));
        assertThat(q.costOfCredit()).isEqualByComparingTo("24000.00");
        assertThat(q.apr()).isBetween(new BigDecimal("0.41"), new BigDecimal("0.43"));
    }

    @Test
    void fees_raise_the_apr_above_the_rate() {
        var noFee = Pricing.quote(terms("0.24", 12, Frequency.MONTHLY, LoanTerms.Method.REDUCING, "0", "0"));
        var upfront = Pricing.quote(terms("0.24", 12, Frequency.MONTHLY, LoanTerms.Method.REDUCING, "2000", "0"));
        var perInstalment = Pricing.quote(terms("0.24", 12, Frequency.MONTHLY, LoanTerms.Method.REDUCING, "0", "100"));
        assertThat(upfront.amountReceived()).isEqualByComparingTo("98000.00");
        assertThat(upfront.apr()).isGreaterThan(noFee.apr());
        assertThat(perInstalment.apr()).isGreaterThan(noFee.apr());
        assertThat(perInstalment.totalRepaid().subtract(noFee.totalRepaid())).isEqualByComparingTo("1200.00");
    }

    @Test
    void zero_rate_loan_has_zero_apr_and_daily_loans_converge() {
        assertThat(Pricing.quote(terms("0", 10, Frequency.MONTHLY, LoanTerms.Method.REDUCING, "0", "0")).apr()).isEqualByComparingTo("0");
        var daily = Pricing.quote(terms("0.20", 365, Frequency.DAILY, LoanTerms.Method.REDUCING, "5000", "0"));
        assertThat(daily.apr()).isBetween(new BigDecimal("0.29"), new BigDecimal("0.31"));
    }

    @Test
    void invalid_terms_are_refused() {
        assertThatThrownBy(() -> terms("0.2", 0, Frequency.MONTHLY, LoanTerms.Method.FLAT, "0", "0")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> terms("0.2", 12, Frequency.MONTHLY, LoanTerms.Method.FLAT, "100000", "0")).isInstanceOf(IllegalArgumentException.class);
    }

    private static String[] run(String... args) {
        var out = new StringWriter();
        var err = new StringWriter();
        int code = LoanPricing.run(args, new PrintWriter(out, true), new PrintWriter(err, true));
        return new String[] {String.valueOf(code), out.toString(), err.toString()};
    }

    @Test
    void cli_apr_schedule_and_compare(@TempDir Path dir) throws Exception {
        var apr = run("apr", "--principal", "100000", "--rate", "0.24", "--term", "12", "--fee", "2000");
        assertThat(apr[0]).isEqualTo("0");
        assertThat(apr[1]).contains("Amount received").contains("98,000.00").contains("APR");

        var csv = dir.resolve("s.csv");
        var schedule = run("schedule", "--principal", "1000", "--rate", "0.12", "--term", "3", "--csv", csv.toString());
        assertThat(schedule[0]).isEqualTo("0");
        assertThat(Files.readAllLines(csv)).hasSize(4).first().isEqualTo("number,payment,principal,interest,fee,balance");

        var offers = Path.of("samples/offers.json").toString();
        var compare = run("compare", offers, "--max-apr", "0.60");
        assertThat(compare[0]).isEqualTo("1");
        assertThat(compare[1]).contains("bank-reducing-24").contains("ABOVE MAX APR");
        assertThat(compare[1].indexOf("bank-reducing-24")).isLessThan(compare[1].indexOf("app-flat-24"));
        assertThat(run("compare", offers)[0]).isEqualTo("0");

        var bad = run("apr", "--principal", "-5", "--rate", "0.2", "--term", "12");
        assertThat(bad[0]).isEqualTo("2");
        assertThat(bad[2]).contains("principal must be positive");
    }

    @Test
    void quotes_are_published_keyed_by_offer_name() throws Exception {
        var producer = new MockProducer<>(true, null, new StringSerializer(), new StringSerializer());
        var q = Pricing.quote(terms("0.24", 12, Frequency.MONTHLY, LoanTerms.Method.REDUCING, "0", "0"));
        try (var p = new QuotePublisher(producer, "pricing.quotes")) {
            assertThat(p.publish(List.of(q))).isEqualTo(1);
        }
        assertThat(producer.history()).singleElement().satisfies(r -> {
            assertThat(r.topic()).isEqualTo("pricing.quotes");
            assertThat(r.key()).isEqualTo("t");
            assertThat(r.value()).contains("\"type\":\"QuoteCalculated\"").contains("\"apr\":0.2400");
        });
    }
}
