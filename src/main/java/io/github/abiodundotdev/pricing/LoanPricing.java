package io.github.abiodundotdev.pricing;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * Command-line loan pricing: true cost (APR), repayment schedules and side-by-side comparison of offers.
 * Exit codes: 0 success, 1 a compared offer breaches --max-apr, 2 invalid input.
 */
@Command(name = "loan-pricing", mixinStandardHelpOptions = true, version = "loan-pricing 1.0.0",
        description = "Price loans: APR and total cost, repayment schedules, and comparison of offers.",
        subcommands = {LoanPricing.Apr.class, LoanPricing.Schedule.class, LoanPricing.Compare.class})
public class LoanPricing implements Runnable {
    @Spec CommandLine.Model.CommandSpec spec;

    public static void main(String[] args) { System.exit(run(args, new PrintWriter(System.out, true), new PrintWriter(System.err, true))); }

    public static int run(String[] args, PrintWriter out, PrintWriter err) {
        var cli = new CommandLine(new LoanPricing());
        cli.setOut(out);
        cli.setErr(err);
        cli.setExecutionExceptionHandler((ex, cmd, parsed) -> {
            cmd.getErr().println("error: " + ex.getMessage());
            return 2;
        });
        return cli.execute(args);
    }

    @Override
    public void run() { spec.commandLine().usage(spec.commandLine().getOut()); }

    static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).findAndRegisterModules();

    /** Loan terms shared by apr and schedule. */
    static class Terms {
        @Option(names = "--principal", required = true, description = "Amount borrowed.") BigDecimal principal;
        @Option(names = "--rate", required = true, description = "Nominal annual rate as a fraction, e.g. 0.24.") BigDecimal rate;
        @Option(names = "--term", required = true, description = "Number of instalments.") int term;
        @Option(names = "--frequency", defaultValue = "MONTHLY", description = "DAILY, WEEKLY, FORTNIGHTLY or MONTHLY (default ${DEFAULT-VALUE}).") Frequency frequency;
        @Option(names = "--method", defaultValue = "REDUCING", description = "REDUCING (amortising) or FLAT (default ${DEFAULT-VALUE}).") LoanTerms.Method method;
        @Option(names = "--fee", defaultValue = "0", description = "Upfront fee deducted from the payout.") BigDecimal fee;
        @Option(names = "--fee-per-instalment", defaultValue = "0", description = "Fee added to every instalment.") BigDecimal feePerInstalment;

        LoanTerms toTerms() { return new LoanTerms("offer", principal, rate, term, frequency, method, fee, feePerInstalment); }
    }

    static class Output {
        @Option(names = "--json", description = "Print JSON instead of text.") boolean json;
    }

    static class Publish {
        @Option(names = "--publish", description = "Publish the quote(s) to Kafka.") boolean publish;
        @Option(names = "--bootstrap", defaultValue = "${env:KAFKA_BOOTSTRAP_SERVERS:-localhost:9094}", description = "Kafka bootstrap servers (default ${DEFAULT-VALUE}).") String bootstrap;
        @Option(names = "--topic", defaultValue = "pricing.quotes", description = "Topic (default ${DEFAULT-VALUE}).") String topic;

        void send(List<Pricing.Quote> quotes, PrintWriter out) throws Exception {
            if (!publish) return;
            try (var p = QuotePublisher.connect(bootstrap, topic)) {
                out.printf("Published %d quote(s) to %s%n", p.publish(quotes), topic);
            }
        }
    }

    static void printQuote(Pricing.Quote q, PrintWriter out) {
        out.printf("%-24s %s%n", "Offer", q.name());
        out.printf("%-24s %,.2f%n", "Principal", q.principal());
        out.printf("%-24s %,.2f%n", "Amount received", q.amountReceived());
        out.printf("%-24s %,.2f x %d (%s)%n", "First instalment", q.instalment(), q.instalments(), q.frequency().name().toLowerCase());
        out.printf("%-24s %,.2f%n", "Total repaid", q.totalRepaid());
        out.printf("%-24s %,.2f%n", "Cost of credit", q.costOfCredit());
        out.printf("%-24s %.2f%%%n", "Advertised rate", q.nominalRate().movePointRight(2));
        out.printf("%-24s %.2f%%%n", "APR", q.apr().movePointRight(2));
        out.printf("%-24s %.2f%%%n", "Effective annual rate", q.effectiveAnnualRate().movePointRight(2));
    }

    @Command(name = "apr", mixinStandardHelpOptions = true, description = "True cost of one loan: APR, effective annual rate, total repaid.")
    static class Apr implements Callable<Integer> {
        @Mixin Terms terms;
        @Mixin Output output;
        @Mixin Publish publish;
        @Spec CommandLine.Model.CommandSpec spec;

        @Override
        public Integer call() throws Exception {
            var out = spec.commandLine().getOut();
            var q = Pricing.quote(terms.toTerms());
            if (output.json) out.println(JSON.writeValueAsString(q)); else printQuote(q, out);
            publish.send(List.of(q), out);
            return 0;
        }
    }

    @Command(name = "schedule", mixinStandardHelpOptions = true, description = "Instalment-by-instalment repayment schedule.")
    static class Schedule implements Callable<Integer> {
        @Mixin Terms terms;
        @Mixin Output output;
        @Option(names = "--csv", description = "Write the schedule as CSV to this file.") Path csv;
        @Spec CommandLine.Model.CommandSpec spec;

        @Override
        public Integer call() throws Exception {
            var out = spec.commandLine().getOut();
            var rows = Pricing.schedule(terms.toTerms());
            if (csv != null) {
                var lines = new ArrayList<String>();
                lines.add("number,payment,principal,interest,fee,balance");
                rows.forEach(r -> lines.add("%d,%s,%s,%s,%s,%s".formatted(r.number(), r.payment(), r.principal(), r.interest(), r.fee(), r.balance())));
                Files.write(csv, lines);
            }
            if (output.json) { out.println(JSON.writeValueAsString(rows)); return 0; }
            out.printf("%4s %14s %14s %12s %10s %16s%n", "#", "Payment", "Principal", "Interest", "Fee", "Balance");
            rows.forEach(r -> out.printf("%4d %,14.2f %,14.2f %,12.2f %,10.2f %,16.2f%n", r.number(), r.payment(), r.principal(), r.interest(), r.fee(), r.balance()));
            return 0;
        }
    }

    @Command(name = "compare", mixinStandardHelpOptions = true,
            description = "Rank offers from a JSON file by APR. Exit code 1 if any offer is above --max-apr (useful as a pricing check in CI).")
    static class Compare implements Callable<Integer> {
        @Parameters(index = "0", description = "JSON array of offers (see samples/offers.json).") Path file;
        @Option(names = "--max-apr", description = "Flag offers above this APR, as a fraction (e.g. 0.60).") BigDecimal maxApr;
        @Mixin Output output;
        @Mixin Publish publish;
        @Spec CommandLine.Model.CommandSpec spec;

        @Override
        public Integer call() throws Exception {
            var out = spec.commandLine().getOut();
            List<LoanTerms> offers = List.of(JSON.readValue(file.toFile(), LoanTerms[].class));
            var quotes = offers.stream().map(Pricing::quote).sorted(Comparator.comparing(Pricing.Quote::apr)).toList();
            var breaches = maxApr == null ? List.<Pricing.Quote>of() : quotes.stream().filter(q -> q.apr().compareTo(maxApr) > 0).toList();
            if (output.json) out.println(JSON.writeValueAsString(quotes));
            else {
                out.printf("%-4s %-22s %10s %10s %16s %16s%n", "Rank", "Offer", "Advertised", "APR", "Cost of credit", "Total repaid");
                for (int i = 0; i < quotes.size(); i++) {
                    var q = quotes.get(i);
                    out.printf("%-4d %-22s %9.2f%% %9.2f%% %,16.2f %,16.2f%s%n", i + 1, q.name(), q.nominalRate().movePointRight(2), q.apr().movePointRight(2),
                            q.costOfCredit(), q.totalRepaid(), breaches.contains(q) ? "  ABOVE MAX APR" : "");
                }
            }
            publish.send(quotes, out);
            return breaches.isEmpty() ? 0 : 1;
        }
    }
}
