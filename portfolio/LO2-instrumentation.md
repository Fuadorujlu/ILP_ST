# Instrumentation

**Purpose.** For LO2 2.3. What I added to the code and the test scaffolding so that behaviour hidden behind a return value or an HTTP status becomes observable, and which tests read it. Everything listed is in the repository at commit addca39.

## Summary

| # | What I added | What it makes observable | Where | Tests that read it | Req |
|---|---|---|---|---|---|
| I1 | Failure-reason log lines in the tariff client | Which R16 failure happened. All four return the same empty result | `RestTariffClient.findTariff` | 4 log tests in `RestTariffClientTest` | R16 |
| I2 | Barrier on save for duplicate manifests | The duplicate race, forced on every run | `BarrierShipmentRepository` (test code) | `ShipmentRegistrationServiceTest.concurrentDuplicatesGiveOneSuccess` (@Disabled, BUG 3) | R3 |
| I3 | Barrier inside the discount duplicate check | The discount race, forced on every run | Spy on `Discount.hasEndedAt` in `DiscountControllerTest` | `DiscountControllerTest.concurrentDiscountsGiveOne201AndOne409` | R34 |
| I4 | Injected `Clock` for every time decision | The exact instant a discount starts and ends | `ClockConfig`, settable clock in `DiscountFixture` | All five discount test classes | R28 to R35 |
| I5 | Raw timings written to `target/registration-times.csv` | The spread of response times, not only pass or fail | `RegistrationPerformanceTest`, CI `slow` job | p95 test and the CI baseline check | R24 |
| I6 | JaCoCo and PIT | What the tests never ran, or ran without checking | `pom.xml` | Every `mvn test`, mutation CI jobs | Adequacy |

## Details

**I1 Failure-reason logs (R16)**

| Failure | Log line | Test |
|---|---|---|
| 404 | `TRF-350 NOT_FOUND` | `notFoundIsLoggedAsNotFound` |
| Server error | `TRF-1 HTTP_500` | `serverErrorIsLoggedAsHttp500` |
| Invalid JSON | `TRF-1 BAD_RESPONSE` | `invalidJsonIsLoggedAsBadResponse` |
| Timeout | `TRF-1 TIMEOUT_OR_IO` | `timeoutIsLoggedAsTimeoutOrIo` |

Each test attaches a Logback `ListAppender`, triggers one failure from a stub server and checks both the empty result and the reason. 4/4 pass. The behaviour R16 requires did not change. Limits are that a tariff body mapping to null logs nothing, and any other runtime error is also logged as BAD_RESPONSE.

**I2 and I3 Barriers (R3, R34)**

| | Shipments (R3) | Discounts (R34) |
|---|---|---|
| Barrier | `CyclicBarrier(2)` with a 2 s timeout, held after the duplicate check | Same, inside `hasEndedAt`, which only runs inside `ConcurrentHashMap.compute` |
| Effect | Both threads pass the check and both save | If the save is atomic the second thread never reaches the barrier, giving one 201 and one 409 |
| Result | Fails, so @Disabled as BUG 3 | Planted non-atomic save caught in 100/100 runs (2 to 5/100 with the barrier around the save) |

**I4 Injected Clock (R28 to R35).** Production uses the system clock and tests move a settable clock. In the model-based test this gives the actions `AdvanceClock`, `JumpBeforeEnd(0s)` and `JumpBeforeEnd(1s)`. A planted fault that kept a discount active at exactly `validUntil` was caught in 0/3 runs with random advances only, and 3/3 on the first try with the boundary jumps.

**I5 Timing output (R24).** 200 registrations of a 10-parcel manifest after 20 warm-up runs. The test prints mean, p95 and a bootstrap 95% CI for p95 (1000 resamples, fixed seed), asserts p95 below 200 ms and writes every time to the CSV. Result is p95 5.57 ms, CI 5.21 to 5.81 ms. The CI `slow` job recomputes p95 from the CSV and fails if it is more than 20% above `perf-baseline.properties`.

**I6 JaCoCo and PIT.** These measure the tests, not the system. JaCoCo fails the build below 90% line or branch coverage. PIT mutates the bytecode and fails below an 85% mutation score. Timing tests and the slow tier are excluded from PIT.

## Not implemented

An earlier plan also had an assert on the total charge, the shipmentRef in the logging context (MDC), a Micrometer timer and store count probes. None of these are in the code, so I do not count them. The service already logs the shipmentRef in its own messages, and `registrationIsLoggedWithItsRef` and `unratedParcelIsLoggedWithItsRef` check that.
