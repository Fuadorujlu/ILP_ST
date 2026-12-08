# Testing techniques, planned and implemented

**Purpose.** For LO3 3.1. The techniques the suite uses, the risk each one targets, and whether it was planned in test-plan.md or added after the planned tests showed a weakness. Requirement IDs refer to requirements.md (R1 to R27) and test-plan.md section 5 (R28 to R35). Numbers are in test-results.md.

**Totals.** 16 techniques. 9 planned and kept, 7 added.

## 1. Techniques

| # | Technique (course term) | Risk it targets | Requirements | Test classes | Planned or added |
|---|---|---|---|---|---|
| 1 | Equivalence partitioning (Y&P Ch. 10, 11) | An input rule handled wrongly for a whole class of values | R1, R2, R9, R12, R14, R16, R33 | ManifestReadTest, ShipmentControllerTest, ManifestMapperTest, SimulationTariffClientTest, DiscountControllerTest | Planned |
| 2 | Boundary value analysis (Y&P Ch. 10) | Off-by-one and rounding faults at the edge of a range | R1, R15, R29, R30, R32 | ManifestReadTest, ChargeCalculatorTest, DiscountServiceTest, DiscountModelTest | Planned |
| 3 | Misuse partitions | Hostile input that is neither valid nor a simple mistake | R2, R14, R16, R33 | ShipmentControllerTest, ManifestReadTest, SimulationTariffClientTest, DiscountControllerTest | Added |
| 4 | Stubs that simulate failures (Y&P Ch. 17) | An outside service failing and taking the registration down with it | R16, R18, R19, R20, R27 | RestTariffClientTest, ShipmentRegistrationServiceTest, ShipmentControllerTest | Planned |
| 5 | Integration testing (Y&P Ch. 21) | A wrong call shape at the S3, DynamoDB or tariff seam | R3, R4, R6, R10 to R13, R16 | S3ManifestArchiveTest, DynamoShipmentRepositoryTest, RestTariffClientTest | Planned |
| 6 | System testing (Y&P Ch. 22) | Parts that work alone but give the wrong status or body together | R1 to R5, R9 to R13, R22, R23, R25, R28, R31, R32, R35 | ShipmentApiIntegrationTest, DiscountApiIntegrationTest | Planned |
| 7 | Real-like service simulation (LocalStack) | Real AWS clients and configuration never running in any test | R4, R6, R13 | AwsStorageTest (slow tier) | Added |
| 8 | Network fault injection (Toxiproxy) | Partial failures that a throwing stub cannot produce | R19, R20 | AwsStorageTest (slow tier) | Added |
| 9 | Timing tests | A hanging tariff service or slow start-up | R18, R22 | RestTariffClientTest, StartupTimeTest | Planned |
| 10 | Statistical performance (p95 with a bootstrap CI) | A latency limit judged on noisy single timings | R24 | RegistrationPerformanceTest | Planned |
| 11 | Concurrency with forced interleaving (barrier) | A check-then-write race that only shows under one thread order | R3, R34 | ShipmentRegistrationServiceTest, DiscountControllerTest | Planned |
| 12 | Model-based, stateful testing (Y&P Ch. 14, jqwik actions) | Faults that depend on the order of actions over time | R28, R30, R32, R34 | DiscountModelTest | Added |
| 13 | Property-based testing (jqwik) | A general rule checked only on a few chosen values | R29, R31, R32 | DiscountPropertiesTest | Added |
| 14 | Metamorphic testing | Random inputs with no cheap expected value | R31, R32 | DiscountMetamorphicTest | Added |
| 15 | Regression testing (Y&P Ch. 22) | A change breaking something that used to work | All | CI workflow, 7 @Disabled("BUG n") tests | Planned |
| 16 | Planted faults and mutation (Y&P Ch. 16) | Tests that run the code but would not fail on a fault | All | PIT, DiscountModelTest, DiscountControllerTest | Added (PIT planned) |

## 2. Planned techniques, why and an example

| # | Why this technique | Example |
|---|---|---|
| 1 | Values the code treats the same way form one class, so one test per class covers a rule with few tests | ManifestReadTest has a blank manifestNo, an empty parcel list and a missing weight as three invalid classes |
| 2 | EP picks values far from the edge. BVA picks the edge, where a wrong comparison changes the answer | weightKg -0.01 and 0 rejected, 0.001 and 0.01 accepted. Charge 1.125 rounds to 1.13 (half-even would give 1.12) |
| 4 | Real services cannot be made to fail on demand. A stub returns 404, 500, broken JSON or no answer every time | RestTariffClientTest covers all 4 R16 failures, each with a log check (4/4). A failed DynamoDB write removes the S3 copy (R20) |
| 5 | Unit tests mock the repository, so they never see the SDK call | The carrier query follows every page (R10). The archive keeps the request bytes unchanged (R4) |
| 6 | Only the whole app shows what an API client sees. Run in-process with in-memory stores, so no Docker | registerReadListAndDelete runs the full lifecycle. An unpriced parcel still gives 201 |
| 9 | A functional test checks the answer, not how long it took | Tariff stub that waits 5 s is cut off within 2000 ms (R18). Health UP in 2078 ms against a 30 s limit (R22) |
| 10 | One timing passes or fails by chance. A CI on p95 shows how sure the result is | p95 5.57 ms, 95% CI 5.21 to 5.81 ms, limit 200 ms |
| 11 | Two plain threads almost never hit the bad order. A barrier forces it on every run | R3 fails (BUG 3, @Disabled). R34 caught in 100/100 runs |
| 15 | Running the whole suite on every change catches a break at once. @Disabled bug tests record bugs without a red build | Fast suite on every push, slow tier on main and nightly, PIT weekly and on changed classes in PRs |

## 3. Added techniques, how I found the need and what it gave

| # | Weakness that showed the need | How I applied it | Result |
|---|---|---|---|
| 3 | Hostile requests to the running API. Empty and `null` bodies gave 500, carrierId `..` gave 201, TRF-99999999999 gave 500 | A misuse row in the level analysis of test-plan.md. Empty bodies, path characters, oversized numbers, `1e1000000000` | Bugs 1, 4 and 5 recorded as @Disabled tests. All discount misuse inputs give 400 |
| 7 | JaCoCo showed 16 missed lines in AwsClientsConfig and PIT 3 mutants with no coverage. Only the AWS profile runs it | LocalStack 3 with S3 and DynamoDB through Testcontainers, app on the AWS profile, tagged `slow` | Full lifecycle passes against real AWS APIs |
| 8 | Stubs only fail a call before the write. A real network can delay, cut, or lose the reply after the write | Toxiproxy between the app and DynamoDB. 3000 ms latency, cut connection, 500 ms timeout on replies only | 3 s latency gives 201 after 6.5 s. Cut gives 500 with no orphan. Lost reply found **BUG 7** |
| 12 | A planted fault (discount still active at exactly `validUntil`) was missed by random clock moves, 0 of 3000 tries (95% upper bound 0.12%) | Actions ApplyDiscount, AdvanceClock, EndEarly, RegisterShipment, plus JumpBeforeEnd(0 s) and JumpBeforeEnd(1 s). 1000 action chains per run | Fault caught by 3/3 seeds on the first try, shrunk to 2 steps. BVA applied to a state machine |
| 13 | Some discount rules are claims about every valid discount, not single cases | One property per rule, 1000 tries each. Charge stays between 0.01 and the original, live price outside the window, never raises the price | All hold. "Never raises" is checked against the frozen original, so a drop in the live fee is not covered (LO5 review I9) |
| 14 | The property tests needed an expected total for every random input (oracle problem) | Three relations. Moving the clock inside the window keeps the charge. A larger discount never gives a higher price. Two registrations in the window have equal totals | All hold over 1000 tries. Discount classes kill 31/31 PIT mutants |
| 16 | Full coverage on the discount classes could not show whether the race or the exact window end was ever reached | PIT on the whole suite with an 85% gate. Planted validUntil fault (row 12). Planted non-atomic save run 100 times, Clopper-Pearson 95% intervals | PIT 92% (115/125). R34 barrier caught the race 2 and 5/100 (CI 0.2 to 7.0% and 1.6 to 11.3%) before the move, 100/100 after (CI 96.4 to 100%), 0 false alarms in 100 runs |

## 4. Differences between the plan and the implementation

| Planned in test-plan.md | Implemented | Effect |
|---|---|---|
| Discount fields on the shipment item, DynamoShipmentRepositoryTest changes | Separate in-memory DiscountRepository keyed by tariffCode, ShipmentItem unchanged | No DynamoDB test covers discounts. R33 identifier tests use tariffCode, not itemId |
| R34 barrier in a repository double, as for R3 | Barrier inside Discount.hasEndedAt | Race caught 100/100 instead of 2 to 5/100 |
| In-window and after-window registration in ShipmentRegistrationServiceTest | DiscountApiIntegrationTest and every DiscountModelTest chain | Tested one level higher |
| R24 re-run with an active discount | RegistrationPerformanceTest has no discount | Still open |
| Ending a discount early out of scope | DiscountModelTest EndEarly action checks DELETE gives 405 and nothing changes | Out of scope, and tested as such |
| R16 invalid JSON partition open | RestTariffClientTest covers it with a log check | All 4 partitions done |
| R3 interleaving test | Exists, fails on BUG 3 | @Disabled until the code is fixed |
