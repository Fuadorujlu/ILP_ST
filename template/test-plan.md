# Test plan

**Purpose.** The LO2 plan. It is the process I follow each time a requirement is added or changed, written in a test-driven style (Y&P Ch. 20), together with what that process produced. Requirements R1 to R27 come from requirements.md. R28 to R35 are defined in section 5.

| Section | Content |
|---|---|
| 1 | The six-step process for a new requirement |
| 2 | Order of building (bottom-up stages) |
| 3 | How my tests shaped the code |
| 4 | Worked example on an existing requirement, R16 |
| 5 | Worked example on a new feature, time-limited discount (R28 to R35) |
| 6 | Traceability, requirement to test class |
| 7 | How the plan is run |

## 1. The process for a new requirement

When a requirement arrives I go through six development steps.

| Step | Question I answer | Output |
|---|---|---|
| 1. Classify | What type of requirement is it (functional, safety, robustness, measurable, qualitative)? Is it stated or derived? | A row in requirements.md with type, level and technique |
| 2. Analyse by level | What does it need at unit, integration, system and process level, and how could it be misused? | The level table below, filled in for this requirement |
| 3. Impact on the existing set | Which existing tests does it change, and which only need to be re-run? | A list of tests to edit and a regression set |
| 4. Performance and quality impact | Does it add time, calls or shared state to a request path? | Either a new timing or concurrency test, or a reason why none is needed |
| 5. Scaffolding | What has to be replaced to test it in isolation (Y&P Ch. 17)? | Mocks, stubs, a fixed Clock or an in-memory profile |
| 6. Red, green, refactor | Write the tests, watch them fail, write the code, then clean up with the tests as a safety net | New tests in the suite and an updated traceability table |

**Level analysis used in step 2**

| Level | What I look for | Typical technique |
|---|---|---|
| Unit | A rule, a calculation or a mapping that can be checked with no outside service | EP, BVA, mocks |
| Integration | A seam to S3, DynamoDB or the tariff service, where the shape of a call or a failure matters | Stubs, mocked clients, stubs that simulate failures |
| System | An HTTP status, a response body or a full lifecycle that a client of the API sees | End-to-end API tests on the in-memory profile |
| Process and quality | Timing, concurrency, start-up, logging and anything the CI run must guard | Timing tests, forced interleaving, log capture, CI |
| Misuse | Hostile or malformed input, such as path characters, empty or huge values | EP on invalid partitions |

I added the misuse row after evaluating the plan. The faults found with a carrierId of ".." and with an empty body showed that my first version only looked at valid input and simple invalid values.

Step 3 is where the test set actually evolves. A new requirement usually adds unit tests that no other test cares about. It mostly affects existing tests at integration and system level, because those tests pass through the code the new requirement changes. So the regression risk sits there, and that is where I look first.

## 2. Order of building

I build bottom-up (Y&P Ch. 21). Parts with no dependencies come first, because their faults are cheap to find and easy to locate. Parts that depend on S3, DynamoDB or the tariff service come later, once the scaffolding that replaces them exists. System tests come last, because of the hierarchy.

| Stage | Functionality | Requirements | Scaffolding | Test classes |
|---|---|---|---|---|
| 1 | Parsing, validation and pricing | R1, R14, R15 | none | ManifestReadTest, ChargeCalculatorTest |
| 2 | Mapping between layers | R8, R9, R16 | none | ManifestMapperTest |
| 3 | Tariff clients | R16, R18 | mocked HTTP server, simulated catalogue | RestTariffClientTest, SimulationTariffClientTest |
| 4 | Storage | R4, R6, R10 to R13 | mocked S3 and DynamoDB clients | S3ManifestArchiveTest, DynamoShipmentRepositoryTest |
| 5 | Registration and query logic | R3, R7, R8, R13, R16, R17, R19 to R21 | mocked repository, archive and tariff client, fixed Clock, barrier repository double | ShipmentRegistrationServiceTest, ShipmentQueryServiceTest |
| 6 | HTTP layer | R2, R3, R9 to R13, R25 | MockMvc with services mocked | ShipmentControllerTest |
| 7 | Full API | R1, R3 to R6, R9 to R13, R16, R23 | whole app in-process with in-memory stores and simulated tariffs | ShipmentApiIntegrationTest |
| 8 | Quality attributes | R18, R22 to R24, R27 | real slow HTTP server, timing harness, log capture | RestTariffClientTest, StartupTimeTest, RegistrationPerformanceTest, ShipmentRegistrationServiceTest |

## 3. How my tests shaped the project

I wrote the tests against the requirements while the code was being built, so several design decisions came directly from what a test needed to check. The table lists the ones that changed the code.

| Test | What it needed | What it changed in the code |
|---|---|---|
| ChargeCalculatorTest, rounding case 1.125 to 1.13 | A result that half-even rounding would get wrong | Charges use BigDecimal with RoundingMode.HALF_UP. A double could not pass this test reliably |
| ShipmentControllerTest, raw bytes passed unchanged | The exact request bytes at the service | The controller takes the body as byte[] and ManifestReader parses a copy. This is what makes the byte-for-byte archive (R4) and kept unknown fields (R5) possible |
| ShipmentApiIntegrationTest, carrierInternalNotes kept | An unknown field to survive the round trip | Confirmed the byte[] design end to end. A DTO-based archive would have dropped the field |
| ShipmentRegistrationServiceTest, fixed clock for registeredAt | A known timestamp to assert on | A java.time.Clock is injected through ClockConfig instead of calling Instant.now(). The discount feature in section 5 reuses this |
| ShipmentRegistrationServiceTest, duplicate throws before anything happens | No archive, no tariff call, no save on a duplicate | The duplicate check is the first line of register(). This also protects R19 |
| ShipmentRegistrationServiceTest, DynamoDB failure removes the archive | The same key to be removed after a failed save | The save is wrapped in a try block that calls archive.remove(manifestKey) and rethrows (R20) |
| ShipmentRegistrationServiceTest, unknown tariff gives UNRATED | Registration to continue without a tariff | The tariff lookup returns Optional and a missing tariff becomes a parcel with null charge, not an exception |
| ManifestMapperTest, unrated parcel has null tariff fields | A ParcelCharge that can represent a missing tariff | The tariff fields in ParcelCharge are nullable and the state is RATED or UNRATED |
| DynamoShipmentRepositoryTest, never a Scan | Proof that lookups use an index | Lookups query manifest-index and carrier-dispatch-index. A Scan would read the whole table on every registration |
| DynamoShipmentRepositoryTest, follows every page | A second page of results from the mock | listByCarrier uses the query paginator instead of a single query (R10) |
| ShipmentControllerTest, summary has no parcels list | A different body for GET than for POST | ShipmentSummary and ShipmentRecord are separate types |
| ShipmentApiIntegrationTest, full cycle in-process | The whole app without Docker or the real tariff service | The inmemory profile with InMemoryManifestArchive, InMemoryShipmentRepository and SimulationTariffClient. This scaffolding became part of the project |
| RestTariffClientTest, 404 and 500 return empty | No exception from the client | findTariff catches every RuntimeException and returns empty |

Two of these also showed me weaknesses that the next round had to cover.

| Weakness | Status |
|---|---|
| The catch-all in RestTariffClient logged every failure as "not found", so a timeout and a 500 looked the same in the logs (R27) | Fixed. Each failure now logs its own reason (LO2-instrumentation.md, I1) |
| The registration service builds the S3 key inline instead of using ManifestKeys, so the key format is only checked through the service test (R21) | Open (LO5-review.md, I12) |

## 4. Worked example on an existing requirement, R16

R16 says that if the tariff service returns 404, a server error or invalid JSON, or does not answer in time, the parcel is marked UNRATED and the registration still succeeds with 201.

**Step 1, classify.** I classified it as a robustness requirement stated in the spec (§3.4). Its risk is high because the tariff service is outside my control and is called once for every parcel.

**Step 2, analyse by level.** I analysed it at each level and came to these conclusions.

| Level | Needed? | Conclusion | Tests |
|---|---|---|---|
| Unit | Yes | The rule "no tariff means UNRATED, total ignores the parcel" is pure logic | ManifestMapperTest unrated parcel, ShipmentRegistrationServiceTest unknown tariff and all-unrated total |
| Integration | Yes | Each failure mode reaches the client in a different way (status code, bad body, no answer), so each one is a separate partition | RestTariffClientTest 404, 500, invalid JSON and timeout, SimulationTariffClientTest unknown codes |
| System | Yes | A client must see 201, not 500, when a parcel cannot be priced | ShipmentApiIntegrationTest unknownTariffStillRegisters |
| Process and quality | Yes | A tariff service that never answers makes every registration slow | Covered by R18 with a timing test |
| Misuse | Yes | A tariff code the client was never meant to handle, such as one too large for an int, must still end as UNRATED | SimulationTariffClientTest hugeTariffNumberIsUnknown (bug 5) |

**Step 3, impact on the existing set.** R16 meddles with the system-level response because it decides between 201 and 500. So the ShipmentApiIntegrationTest lifecycle test and the ShipmentControllerTest registration test had to be re-run, and the total of 16.99 had to be checked with one parcel UNRATED (8.25). The pricing unit tests (ChargeCalculatorTest) are not affected, because the calculator is never called for an unrated parcel.

**Step 4, performance impact.** R16 does affect performance by its nature. A failure only becomes UNRATED after the call returns, so a slow tariff service delays the whole request. This is why I derived R18 (cut-off after 2000 ms per call, n × 2 s + 1 s for n parcels) and why R24 is measured with the tariff service stubbed.

**Step 5, scaffolding.** A mocked HTTP server for status codes and bad bodies. A real local HTTP server that accepts the connection and waits 5 s, for the timeout. The simulated catalogue for system tests.

**Result.** The analysis gave four failure partitions. 404, 500, invalid JSON and the timeout are all tested at integration level, each with a log check for its failure reason (4/4). The system test shows an unknown tariff still gives 201. Testing this seam also exposed two faults, a tariff code too large for an int (bug 5) and a tariff with no fees (bug 6). Both are kept as disabled tests.

## 5. Worked example on a new feature, time-limited discount

This section was written before the feature was built. It shows the same process applied to a requirement that did not exist yet. Staff can set a lower price for an item for a fixed time window. Where the built feature differs from this plan is listed in LO3-techniques.md section 3, and the results are in test-results.md.

**Step 1, classify.** The feature adds eight requirements.

| ID | Requirement | Type |
|---|---|---|
| R28 | Staff can set a discounted price for an item for a fixed time window. | Functional |
| R29 | 0.01 <= new price < originalValue. An item with originalValue 0.01 cannot be discounted (400). | Functional, measurable |
| R30 | 1 day <= duration <= 7 days, otherwise 400. | Functional, measurable |
| R31 | Shipments registered inside the window use the discounted price. Shipments registered before it are unchanged. | Functional |
| R32 | When the window ends the price reverts to originalValue with no manual action. | Functional |
| R33 | Unknown itemId returns 404. Blank or malformed itemId returns 400. | Robustness |
| R34 | An item with an active discount cannot be discounted again (409). Two concurrent requests give one success and one 409. | Functional, concurrency |
| R35 | Every endpoint of the feature returns the documented HTTP status and body. | System |

Out of scope is ending a discount early.

**Step 2, analyse by level.** I analysed the feature and concluded that it needs tests at every level, and that most of its risk is at the boundaries of price and time.

| Level | Test | Technique | Req |
|---|---|---|---|
| Unit | New price 0.00 rejected, 0.01 accepted, originalValue - 0.01 accepted, originalValue rejected | BVA | R29 |
| Unit | Item with originalValue 0.01 rejected | BVA | R29 |
| Unit | Duration just under 1 day rejected, exactly 1 day and 7 days accepted, just over 7 days rejected | BVA | R30 |
| Unit | With a fixed Clock, price is discounted one second before the end and original exactly at the end | BVA, scaffolding | R31, R32 |
| Unit | Blank, malformed and unknown itemId | EP | R33 |
| Integration | Discount fields are stored and read back, S3 and DynamoDB stay in sync | Integration with stubs | R28, R19 |
| Integration | Shipment registered inside the window is stored with the discounted price, an older shipment is unchanged | Integration with stubs | R31 |
| System | POST discount returns 201, invalid input 400, unknown item 404, active discount 409 | End-to-end API | R35 |
| Process | Two discount requests forced to interleave with a barrier give one 201 and one 409 | Concurrency (beyond course) | R34 |
| Process | Registration time with active discounts stays within the R24 limit | Timing test | R24 |
| Misuse | Negative, huge or non-numeric price, a window that ends before it starts, an itemId with path characters | EP on invalid partitions | R29, R30, R33 |

**Step 3, impact on the existing set.** The feature meddles with pricing, which reaches the system level through totalCharge. So these existing tests change or must be re-run.

| Existing test | Effect |
|---|---|
| ChargeCalculatorTest | Unchanged. The calculator still prices from a tariff. The discount is applied to the item value before it |
| ShipmentRegistrationServiceTest, successful registration | Gains a case inside a window and one outside it. The fixed Clock already exists |
| ShipmentApiIntegrationTest, full cycle | Re-run as regression. Totals must stay 16.99 when no discount is active |
| ShipmentControllerTest | Re-run unchanged. The new endpoint gets its own controller tests |
| DynamoShipmentRepositoryTest, put | Changes, because the item gains originalCharge, discountAmount, validFrom and validUntil |
| RegistrationPerformanceTest | Re-run with active discounts, and the p95 compared with the current result |

**Step 4, performance impact.** Computing the effective price adds one comparison of the current time against the window for each parcel, so the cost per request is negligible. It does not add a call to an outside service. I still re-run the R24 timing test, because a stored lookup of the active discount would add a read to every registration.

**Step 5, scaffolding.** The injected Clock from section 3 lets a test jump to any moment of the window without waiting. A barrier in a repository double forces the R34 interleaving, the same way BarrierShipmentRepository does for R3.

**Design decisions from testing.**

- The effective price is computed from the current time, not stored, so nothing has to switch it back when the window ends (R32).
- discountAmount is stored and the percentage is derived from it, so rounding happens in one place only.
- Boundary analysis showed that a minimum price of 1.00 left items priced 1.00 with no valid discount. Lowering the minimum to 0.01 moved the same gap to items priced 0.01, so R29 now states that they cannot be discounted.

## 6. Traceability

Each requirement is traced to the tests planned for it, the level and the technique. The last column names the test class that holds or will hold them.

| Req | Planned tests | Level | Technique | Test class |
|---|---|---|---|---|
| R1 | Each validation rule with valid and invalid classes, edges such as weightKg 0 and the smallest positive value | Unit, system | EP, BVA | ManifestReadTest, ShipmentApiIntegrationTest |
| R2 | Malformed JSON and an empty body return 400 | Unit, system | EP, misuse | ShipmentControllerTest, ShipmentApiIntegrationTest |
| R3 | Duplicate manifestNo returns 409 and nothing is written. Two identical requests forced to interleave | Unit, integration, system | Mocks, concurrency | ShipmentRegistrationServiceTest, DynamoShipmentRepositoryTest, ShipmentControllerTest, ShipmentApiIntegrationTest |
| R4 | Archived bytes equal the raw request body | Integration, system | Integration with stubs | S3ManifestArchiveTest, ShipmentApiIntegrationTest |
| R5 | Unknown fields are kept in the stored copy | System | EP | ShipmentApiIntegrationTest |
| R6 | Index item has the spec attributes and types | Integration | Integration with stubs | DynamoShipmentRepositoryTest |
| R7 | Parcels are numbered in order and counted | Unit | Mocks | ShipmentRegistrationServiceTest |
| R8 | Total over all-rated, all-unrated and mixed parcels | Unit | EP, mocks | ShipmentRegistrationServiceTest |
| R9 | Summary for a known shipment, 404 problem report for an unknown one | Unit, system | End-to-end API | ShipmentControllerTest, ManifestMapperTest, ShipmentApiIntegrationTest |
| R10 | All pages of the carrier index are followed, oldest first | Integration, system | Integration with stubs | DynamoShipmentRepositoryTest, ShipmentControllerTest, ShipmentApiIntegrationTest |
| R11 | Archived manifest is returned byte for byte | Integration, system | Integration with stubs | S3ManifestArchiveTest, ShipmentControllerTest, ShipmentApiIntegrationTest |
| R12 | Missing manifest gives empty at storage level and 404 at the API | Integration, system | EP | S3ManifestArchiveTest, ShipmentApiIntegrationTest |
| R13 | Delete returns 204 and removes both the item and the object | Unit, integration, system | Mocks, end-to-end API | ShipmentControllerTest, S3ManifestArchiveTest, DynamoShipmentRepositoryTest, ShipmentApiIntegrationTest, ShipmentQueryServiceTest |
| R14 | Non-UUID identifiers, including path characters such as "..", are rejected | Unit, system | EP, misuse | ManifestReadTest |
| R15 | Spec charge examples, rounding half-up at two decimals | Unit | EP, BVA | ChargeCalculatorTest |
| R16 | Unknown code, server error, invalid JSON and timeout each leave the parcel UNRATED | Unit, integration, system | Stubs that simulate failures | ManifestMapperTest, RestTariffClientTest, SimulationTariffClientTest, ShipmentRegistrationServiceTest, ShipmentApiIntegrationTest |
| R17 | One tariff call per parcel | Unit | Mocks | ShipmentRegistrationServiceTest |
| R18 | An unresponsive tariff stub is cut off within the time limit | Integration | Timing test | RestTariffClientTest |
| R19 | Nothing is written after a validation failure or a duplicate | Unit, integration | Integration with stubs | ShipmentRegistrationServiceTest, ShipmentQueryServiceTest, ShipmentControllerTest |
| R20 | A failed index write removes the archived manifest and returns 500 | Unit, system | Stubs that simulate failures | ShipmentRegistrationServiceTest, ShipmentControllerTest |
| R21 | S3 key follows the spec format | Unit | Mocks | ShipmentRegistrationServiceTest |
| R22 | Health is UP within the start-up limit | System | Timing test | StartupTimeTest, ShipmentApiIntegrationTest |
| R23 | A request succeeds after a failed one | System | End-to-end API | ShipmentApiIntegrationTest |
| R24 | Repeated registrations, p95 with a confidence interval | System | Statistical performance | RegistrationPerformanceTest |
| R25 | Error bodies are problem reports with no stack trace | Unit, system | Inspection, end-to-end API | ShipmentControllerTest, ShipmentApiIntegrationTest |
| R26 | Controllers never call AWS or the tariff service directly | Code | Inspection | review checklist |
| R27 | Each registration, unrated parcel, clean-up and delete is logged with its shipmentRef | Unit | Log capture | ShipmentRegistrationServiceTest |

## 7. How the plan is run

All tests run on every push through the CI workflow, so each stage is a regression suite for the stages after it. When a new requirement goes through section 1, its regression set from step 3 is run before and after the change. A test that exposes a real bug is kept and marked disabled with the bug described, so the finding is recorded and the build stays green. Coverage from JaCoCo and the mutation score from PIT are checked against the CI gates (90% line and branch coverage, 85% mutation score).
