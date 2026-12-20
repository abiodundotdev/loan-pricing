# loan-pricing

A **command-line tool for the true cost of a loan**, in Java 21 with picocli. It turns an advertised offer (rate, term, fees, flat or reducing balance, daily to monthly instalments) into the numbers a borrower and a regulator care about: the **APR**, the effective annual rate, the amount actually received, the total repaid and the cost of credit. It also prints full repayment schedules and ranks competing offers. Quotes can be published to **Kafka** so pricing decisions are recorded for audit.

Why it matters: a "24% flat" loan with fees is not a 24% loan. In the sample below it costs 41.7% a year, and a weekly micro-loan advertised at 30% costs 64.3%.

## Usage

```bash
./gradlew installDist
alias loan-pricing=build/install/loan-pricing/bin/loan-pricing

loan-pricing apr --principal 100000 --rate 0.24 --term 12 --fee 2000
loan-pricing schedule --principal 500000 --rate 0.30 --term 52 --frequency WEEKLY --method FLAT --csv schedule.csv
loan-pricing compare samples/offers.json --max-apr 0.60
loan-pricing compare samples/offers.json --json --publish --bootstrap localhost:9094
```

```
Rank Offer                  Advertised        APR   Cost of credit     Total repaid
1    bank-reducing-24           24.00%     25.97%        72,357.58       567,357.58
2    paygo-device-daily         20.00%     30.69%        76,801.82       551,801.82
3    app-flat-24                24.00%     41.70%       120,000.00       620,000.00
4    weekly-micro-loan          30.00%     64.29%       175,400.24       660,400.24  ABOVE MAX APR
```

| Command | Purpose |
|---|---|
| `apr` | One offer: amount received, instalment, total repaid, cost of credit, APR, effective annual rate |
| `schedule` | Instalment-by-instalment table (payment, principal, interest, fee, balance); `--csv` writes a file |
| `compare` | Ranks a JSON file of offers by APR; `--max-apr` flags breaches |

Shared options: `--frequency DAILY|WEEKLY|FORTNIGHTLY|MONTHLY`, `--method REDUCING|FLAT`, `--fee` (deducted from the payout), `--fee-per-instalment`, `--json`.

**Exit codes:** `0` success, `1` at least one compared offer is above `--max-apr`, `2` invalid input. That makes `compare --max-apr` usable as a pricing guard in a CI pipeline: a product change that pushes an offer over a regulatory or internal APR cap fails the build.

## How the numbers are calculated

- **Reducing balance:** the standard amortising instalment `P·r / (1 − (1 + r)^−n)` with `r` the periodic rate; interest each period on the outstanding balance; the last instalment absorbs rounding so the balance ends at exactly zero.
- **Flat:** interest on the original principal for every period, the method many consumer and micro-lenders advertise.
- **APR:** the internal rate of return of the borrower's real cash flows (amount received at the start, every payment including fees after), multiplied by periods per year. The periodic rate is solved with **Newton-Raphson**, falling back to bisection if it does not converge, so daily schedules with 365 instalments solve reliably.
- **Effective annual rate:** `(1 + periodic IRR)^periods − 1`, the compounded cost.
- Money is `BigDecimal` at 2 decimal places with banker's rounding; only the rate solver uses `double`.

## Kafka

| Topic | Direction | Key | Event |
|---|---|---|---|
| `pricing.quotes` | produced with `--publish` | offer name | `QuoteCalculated` with an event id, timestamp and the full quote |

The producer uses `acks=all` and idempotence, and waits for each send to be acknowledged before reporting success, so a quote that the tool says it published really reached the broker. `docker compose up -d` starts a local single-node Kafka (KRaft) on `localhost:9094` and Kafka UI on `localhost:8090`.

## Tests

`./gradlew test`

- **Maths:** APR equals the nominal rate for a fee-free reducing loan; schedules end at zero and principal sums to the loan for both methods; flat 24% costs about 42%; upfront and per-instalment fees raise the APR; zero-rate loans; 365-instalment daily loans converge; invalid terms refused.
- **CLI:** `apr`, `schedule --csv` and `compare` output and exit codes, including the `--max-apr` breach and invalid input.
- **Kafka:** quotes published keyed by offer name, checked with Kafka's `MockProducer`.

CI builds, tests, smoke-runs the installed CLI and uploads the distribution; CodeQL and Dependabot run as well.

## Licence

MIT
