# Mobile money sandbox

[![CI](https://github.com/bryannahabwe/mobile-money-sandbox/actions/workflows/ci.yml/badge.svg)](https://github.com/bryannahabwe/mobile-money-sandbox/actions/workflows/ci.yml)

A small payments API that collects money from mobile wallets and pays money out to them, written to show
how to stay correct when the provider does not. It comes with a simulated provider that loses answers,
repeats webhooks and gets its own statement wrong on request. It never talks to a real one.

Java 25, Spring Boot 4.2, PostgreSQL 17, Flyway, Testcontainers.

## The problem

You ask a mobile-money provider to send UGX 30,000 to a customer, and the request times out. Did the
money move?

- If you assume it failed and try again, you may pay twice.
- If you assume it worked, you may tell a customer they were paid when they were not.

The only safe answer is "I don't know yet". This project treats that as a normal state and builds the rest
around it.

## Try it

You need Docker and curl.

```bash
./demo.sh
```

It starts everything and walks through six cases, printing what happened to each payment. This is the one
where the provider pays but its answer is lost:

```
3. Pay out UGX 30,000. The provider pays, but its answer is lost and no webhook comes.
  now PENDING, with the money reserved:
  MERCHANT_BALANCE    70000
  PAYOUTS_IN_FLIGHT   30000
  PROVIDER_FLOAT      100000
  now SUCCEEDED
    API: requested
    SUBMIT: outcome unknown (no answer), will ask the provider
    STATUS_CHECK: SUCCEEDED
```

Afterwards the API docs are at <http://localhost:8080/docs>. If port 8080 or 8081 is taken, set `API_PORT`
or `SIMULATOR_PORT`. To stop and delete everything:

```bash
docker compose down --volumes
```

To run the tests you need Docker and any JDK from 17 up. Gradle downloads JDK 25 if you do not have it, and
the tests start their own PostgreSQL.

```bash
./gradlew build
```

## How it works

```mermaid
flowchart LR
    client([Client]) -->|"POST with Idempotency-Key"| api[Payments]
    api -->|"1. save as PENDING, reserve payout"| db[(PostgreSQL<br/>payments + ledger)]
    api -->|"2. send once, never retried"| provider[Provider simulator]

    provider -->|"signed webhook"| hook[Webhooks]
    checker[Status checker] -->|"what happened to this one?"| provider
    recon[Nightly reconciliation] -->|"daily statement"| provider

    hook --> settle{{Settlement}}
    checker --> settle
    recon --> settle
    settle -->|"status + ledger entry,<br/>one transaction"| db
```

A payment is `PENDING`, then `SUCCEEDED` or `FAILED`, and never changes again. There are three ways to learn
the outcome, and all of them go through [`Settlement`](payments-api/src/main/java/io/github/bryannahabwe/momo/payment/Settlement.java),
which locks the payment and lets the first final answer win.

If you only read three files, read that one,
[`PaymentService`](payments-api/src/main/java/io/github/bryannahabwe/momo/payment/PaymentService.java) and
[`V1__payments_and_ledger.sql`](payments-api/src/main/resources/db/migration/V1__payments_and_ledger.sql).

## Decisions and what they cost

**The payment is saved as `PENDING` before the provider is called.** A timeout, a 5xx and a crash halfway
through the call all leave the same row behind, so one status checker handles all three. *Cost:* a payment
whose answer was lost takes seconds or minutes to resolve instead of being retried at once.

**A write is sent once.** Nothing retries it, including the HTTP client: Java's older `HttpURLConnection`
can resend a failed POST by default, so this uses `java.net.http.HttpClient`, and
[a test](payments-api/src/test/java/io/github/bryannahabwe/momo/provider/ProviderClientTest.java) counts the
requests on the wire. Only a clear refusal or a connection that was never made counts as a failure. *Cost:* a
brief provider outage fails some payments that a retry would have saved.

**Our payment id is the provider's reference.** It exists before the call, so we can ask about a payment even
if we never saw a reply.

**"Not found" is only believed after a waiting period.** Straight after a write it may just mean the write is
still on its way. *Cost:* a payout that never arrived keeps its money reserved for five minutes. If the
provider acts on it even later, reconciliation reports it.

**The idempotency key is a unique column on the payment.** The database decides which of two simultaneous
requests wins, and there is no second store to keep in step. The same key with different details gets a 422.
*Cost:* a repeated request returns the payment as it is now, not a copy of the first response. A payout
refused for lack of funds saves nothing, so its key can be used again.

**Webhooks are applied in the same transaction that remembers them.** A duplicate finds its event id taken and
does nothing. If applying one fails, it is forgotten as well and the provider's redelivery works. Order does
not matter, because a late `PENDING` cannot reopen a settled payment.

**PostgreSQL guards the ledger too.** Entries must balance at commit, cannot be edited or deleted, and cannot
take an account below zero, even if the Java code is wrong. *Cost:* each balance is one row, so payments queue
briefly on it. That is the first thing to split if volume grows.

**Reconciliation reports and does not repair.** It compares the provider's statement with the ledger and
finishes payments that are still pending. When the two disagree about money, a person should decide.

## What the tests prove

All but the last row run over HTTP against a real PostgreSQL and the simulator. After each of those tests,
every account balance is checked against the sum of its ledger lines.

| Case | Test |
|---|---|
| 20 copies of one request at the same moment make one payment | `PaymentTest` |
| 10 simultaneous payouts cannot spend the same money twice | `PaymentTest` |
| Timeout after the provider paid: resolved by asking, paid once | `UnknownOutcomeTest` |
| A request that never arrived gives the money back, but not too early | `UnknownOutcomeTest` |
| A webhook and a status check at the same moment settle once | `UnknownOutcomeTest` |
| Duplicate, out-of-order, forged, altered and expired webhooks | `WebhookTest` |
| Every kind of reconciliation mismatch is reported and none is corrected | `ReconciliationTest` |
| Unbalanced entries and edits are refused by the database | `LedgerTest` |
| A dropped connection or timeout never sends a write twice | `ProviderClientTest` |

## Make the provider misbehave

The last two digits of the phone number choose what the simulator does.

| Number | What happens |
|---|---|
| `256770000001` | Accepted, then declined by the customer |
| `256770000002` | Refused with a 400 |
| `256770000003` | Money moves, but the answer is too late and no webhook is sent |
| `256770000004` | The same webhook arrives three times |
| `256770000005` | The `SUCCEEDED` webhook arrives before the `PENDING` one |
| `256770000006` | Answers 503 and records nothing |
| `256770000007` | The daily statement shows UGX 500 too much |
| Anything else | Works normally |

## Left out

This is a sandbox, not a product. To keep it readable in one sitting, it has no authentication or separate
merchants, no currency but UGX, no fees, refunds or reversals, and no circuit breaker or metrics. The
simulator keeps its transactions in memory, so restarting it alone makes reconciliation complain, correctly.
A real version would need all of these, starting with authentication and idempotency keys scoped to each
caller.

## Licence

[MIT](LICENSE)
