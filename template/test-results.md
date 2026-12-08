# Test results

Results for commit addca39. Requirement IDs refer to requirements.md (R1 to R27) and test-plan.md section 5 (R28 to R35).

## Summary

| Quality | Evidence | Result |
|---|---|---|
| Correctness | Fast suite (`mvn test`), 110 tests | 104 pass, 0 fail, 6 skipped known bugs |
| | Coverage (JaCoCo) | 94.6% line (417/441), 95.6% branch (65/68) |
| | Mutation score (PIT) | 92% (115/125), discount classes 31/31 |
| Resilience | Tariff failures (404, 500, invalid JSON, timeout) | All give UNRATED and 201, 4/4 failure logs checked |
| | Slow suite (`mvn test -Pslow`), LocalStack and Toxiproxy | 6 tests, 5 pass, 1 skipped (BUG 7) |
| | DynamoDB 3 s latency / cut connection | 201 after 6.5 s / 500 with no orphaned manifest |
| Performance | R24 p95 of 200 registrations | 5.57 ms, 95% CI 5.21 to 5.81 ms (limit 200 ms) |
| | R22 start-up | 2.1 s (limit 30 s) |
| Concurrency safety | Planted race on R34 | Caught in every run (100/100, 95% lower bound 96.4%), 0 false alarms in 100 runs |

![Line, branch and mutation score as the suite grew](test-results-chart.png)

## Requirements

| ID | Status | Main tests |
|---|---|---|
| R1 | Pass | ManifestReadTest, ShipmentApiIntegrationTest |
| R2 | Fail (BUG 1) | ShipmentControllerTest |
| R3 | Fail (BUG 3) | ShipmentRegistrationServiceTest, DynamoShipmentRepositoryTest |
| R4 | Pass | S3ManifestArchiveTest, ShipmentApiIntegrationTest, AwsStorageTest |
| R5 | Pass | ShipmentApiIntegrationTest |
| R6 | Pass | DynamoShipmentRepositoryTest, AwsStorageTest |
| R7 | Pass | ShipmentRegistrationServiceTest |
| R8 | Pass | ShipmentRegistrationServiceTest |
| R9 | Pass | ShipmentControllerTest, ManifestMapperTest, ShipmentApiIntegrationTest |
| R10 | Pass | DynamoShipmentRepositoryTest, ShipmentApiIntegrationTest |
| R11 | Pass | S3ManifestArchiveTest, ShipmentApiIntegrationTest |
| R12 | Pass | S3ManifestArchiveTest, ShipmentApiIntegrationTest |
| R13 | Pass | ShipmentControllerTest, ShipmentQueryServiceTest, AwsStorageTest |
| R14 | Fail (BUG 4) | ManifestReadTest |
| R15 | Pass | ChargeCalculatorTest |
| R16 | Fail (BUG 5, BUG 6) | RestTariffClientTest, SimulationTariffClientTest, ShipmentRegistrationServiceTest |
| R17 | Pass | ShipmentRegistrationServiceTest |
| R18 | Pass | RestTariffClientTest |
| R19 | Fail (BUG 2, BUG 7) | ShipmentRegistrationServiceTest, AwsStorageTest |
| R20 | Pass | ShipmentRegistrationServiceTest, AwsStorageTest |
| R21 | Pass | ShipmentRegistrationServiceTest |
| R22 | Pass | StartupTimeTest |
| R23 | Pass | ShipmentApiIntegrationTest |
| R24 | Pass | RegistrationPerformanceTest |
| R25 | Pass | ShipmentControllerTest, ShipmentApiIntegrationTest |
| R26 | Pass (inspection) | Review checklist |
| R27 | Pass | ShipmentRegistrationServiceTest |
| R28 | Pass | DiscountModelTest, DiscountApiIntegrationTest |
| R29 | Pass | DiscountServiceTest, DiscountPropertiesTest |
| R30 | Pass | DiscountServiceTest, DiscountModelTest |
| R31 | Pass | DiscountMetamorphicTest, DiscountApiIntegrationTest |
| R32 | Pass | DiscountModelTest, DiscountPropertiesTest |
| R33 | Pass | DiscountServiceTest, DiscountControllerTest |
| R34 | Pass | DiscountControllerTest, DiscountModelTest |
| R35 | Pass | DiscountControllerTest, DiscountApiIntegrationTest |

30 of 35 pass. The 5 failing requirements come from the 7 bugs below.

## Bugs found

Each bug has a `@Disabled("BUG n")` test that fails when enabled.

| Bug | Req | Behaviour |
|---|---|---|
| 1 | R2 | Empty body gives 500 instead of 400 |
| 2 | R19 | Pricing failure after archiving leaves the manifest in S3 |
| 3 | R3 | Two concurrent duplicates both pass the duplicate check |
| 4 | R14 | carrierId `..` reaches the S3 key |
| 5 | R16 | TRF-99999999999 crashes the simulation tariff client |
| 6 | R16 | Tariff without fees throws instead of giving UNRATED |
| 7 | R19 | Lost DynamoDB reply deletes the manifest but keeps the record |

## Surviving mutants

| Location | Cause |
|---|---|
| DynamoShipmentRepository:80 (2 mutants) | The "manifest does not exist" case is not tested |
| InMemoryShipmentRepository:41 | Carrier filter not tested with two carriers |
| TariffClientConfig:21 | Connect timeout not tested, only read timeout |
| ClockConfig:16 | A null Clock bean is not detected |

5 more mutants have no coverage (AwsClientsConfig x3 run only in the slow tier, unused ManifestKeys.keyFor, ProblemReportAdvice wrong-type handler).

Full reports are in the CI artifacts (surefire-reports, jacoco-report, pit-report, slow-surefire-reports) and under `target/` locally.