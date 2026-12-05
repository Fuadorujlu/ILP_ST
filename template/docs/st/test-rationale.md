# Test rationale: Dispatch Manifest Hub (CW2)

This file explains how I extended the test suite of my CW2 service: what each new test targets, which
technique I used, why I needed it, and what happened when I ran it. Requirement references are to the
CW2 spec (`cw2 spec v3.pdf`): sections §2–§4, the auto-marker plan P1–P9 / N1–N9 (Appendix B) and the
testing requirements (Appendix F).

## 1. Style analysis (how I write code and tests)

Before adding anything I re-read the 38 existing tests and the main code so the new tests match them.

**Production code**
- Spring Boot 3.4 / Java 21, layered as `controller → service → repository/client`, with interfaces
  (`ManifestArchive`, `ShipmentRepository`, `TariffClient`) in front of every external system.
- Immutable records for DTOs and the model (`ShipmentItem`, `Tariff`, `RatedParcel`). Money is
  `BigDecimal` everywhere.
- Constructor injection; `Clock` is injected, so time can be fixed in tests.
- Failures are domain exceptions (`DuplicateManifestException`, `ShipmentNotFoundException`,
  `ManifestValidationException`) turned into a `ProblemReport` by one `@RestControllerAdvice`.
- My personal habits: build a local variable and return it (`ShipmentItem shipmentItem = new ...; return shipmentItem;`),
  `if(`/`else{`/`try{` without a space, explicit `Optional.isPresent()` branches rather than `map/orElseThrow`.

**Tests**
- **Frameworks:** JUnit 5, AssertJ for every assertion (`assertThat`, `assertThatThrownBy`,
  `isEqualByComparingTo` for `BigDecimal`, `extracting`, `containsExactly`), Mockito via
  `@ExtendWith(MockitoExtension.class)` + `@Mock` (strict stubs), `ArgumentCaptor` to inspect SDK
  requests, `verify / never / verifyNoInteractions`.
- **Levels:**
  - pure unit tests that create the object with `new` (`ChargeCalculatorTest`, `ManifestMapperTest`);
  - unit tests with mocked collaborators (`ShipmentRegistrationServiceTest`);
  - adapter tests against a mocked SDK client (`S3ManifestArchiveTest`, `DynamoShipmentRepositoryTest`,
    including a real `QueryIterable` over a mocked `query` to test pagination);
  - HTTP client tests against `MockRestServiceServer`;
  - slice tests with `@WebMvcTest` + `@MockitoBean` services + MockMvc `jsonPath`;
  - one full-stack test with `@SpringBootTest`, the `inmemory` profile and `tariff-service.mode=simulation`.
- **Naming:** package-private class `<ClassUnderTest>Test` in the same package as the class; test methods are
  camelCase sentences that state the behaviour, with no `test`/`should` prefix
  (`unknownCodeGivesNoTariff`, `duplicateManifestIs409`, `failedIndexWriteRemovesTheArchivedManifest`).
- **Layout:** arrange / act / assert separated by blank lines, no `// given` comments. A short lowercase
  `//` comment only where the reason is not obvious (e.g. the hand calculation behind a rounding case).
- **Fixtures:** the spec's sample UUIDs as `private static final String` constants (`CARRIER_ID`,
  `MANIFEST_NO`, `SHIPMENT_REF`), `RAW` bytes containing `carrierInternalNotes`, `private final` sample
  objects, and small `private` builder helpers (`manifest(...)`, `shipment(ref, date)`) that build a local and return it.
  JSON request bodies are text blocks. Checked exceptions are simply declared with `throws Exception`.
- **Javadoc** on a test class when its scope is not obvious ("X against a mocked Y").

I followed all of this in the new tests. New things the old suite did not have:
- jqwik `@Property` classes, named `<Class>PropertyTest` so Surefire picks them up;
- `@Disabled("BUG: ...")` on tests that expose a defect (see §3). I kept them in the suite as documentation
  but disabled so that `mvn verify` and PIT stay green. Removing `@Disabled` reproduces the bug.

The only non-test file I changed is `pom.xml`, and only to add test tooling: JaCoCo (prepare-agent +
report on `verify`), PIT (`pitest-maven` + `pitest-junit5-plugin`, run on demand) and `jqwik` with test
scope. The Surefire `argLine` now starts with `@{argLine}` so the JaCoCo agent is attached. The Docker
build uses `-DskipTests`, so none of this changes the image.

### 1.1 Class → requirement → test map (before I added anything)

| Class / public method | Requirement (spec) | Tests before | Gap I found |
|---|---|---|---|
| `ChargeCalculator.charge` | §3.3 step 5.2 formula, half-up to 2 dp | `ChargeCalculatorTest` (2: spec examples, one .5 rounding case) | no case just below .5, no check of scale 2, no case that tells "surcharge on everything" apart from "surcharge on the weight part only", no invariants |
| `ManifestReader.read` | §2.2 validation table, N1–N5 | only indirectly through 4 bodies in the API test and 1 malformed body in the controller test | most rules had no direct test, the violation texts were never asserted, the `weightKg > 0` boundary was tested at 0 only, no `null` or empty body |
| `ShipmentRegistrationService.register` | §3.3 steps 2–8, §3.4, §4.0 order + clean-up, P2/P3/P7/N9 | `ShipmentRegistrationServiceTest` (4: RATED, UNRATED, duplicate, failed put) | order of operations not asserted, `parcelNo` with an UNRATED parcel in the middle, all-UNRATED total, the stored item never compared field by field, UUID format, S3 failure, failure *during pricing*, concurrent duplicates |
| `ShipmentQueryService.find / listByCarrier / manifest / delete` | §2.1, P4–P6, P8–P9, N6–N8, deletion policy | **none directly**; only the happy path in the API test | 4 lines + 3 branches never ran (manifest missing from S3, delete of an unknown ref), deletion order not checked |
| `ManifestMapper.toTariff / toParcelCharge / toRecord / toSummary` | §3.2 (internal model), §2.2 response shapes | `ManifestMapperTest` (4) | parcel order and most record fields not asserted, empty list |
| `RestTariffClient.findTariff` | §3.1, §3.2 ("no tariff" on 404/timeout/error), App. F | `RestTariffClientTest` (3: 200, 404, 500) | timeout, other 4xx, empty or unreadable 200 body, unknown fields, path encoding, 200 with missing fees |
| `SimulationTariffClient.findTariff` | §3.1 catalog TRF-1…TRF-500 | `SimulationTariffClientTest` (2) | upper boundary TRF-500, two tiers never checked, step wrap-around, malformed codes, `int` overflow |
| `S3ManifestArchive.archive / fetch / remove` | §4.1 (exact bytes, `application/json`, NoSuchKey → empty) | `S3ManifestArchiveTest` (4) | the fetch request was never inspected, other S3 errors, non-ASCII bytes, failed put |
| `DynamoShipmentRepository.put / get / manifestExists / listByCarrier / remove` | §4.2, App. D, "never Scan" | `DynamoShipmentRepositoryTest` (6) | `manifestExists` false branch (survived 2 mutants), `limit(1)`, key-condition strings, empty carrier, `16.90` keeping its trailing zero, `0.00`, SDK errors propagating |
| `ManifestKeys.keyFor` | §4.1 key layout | none (0 % covered) | everything |
| `InMemoryShipmentRepository`, `InMemoryManifestArchive` | test doubles behind the API test | only indirectly | the carrier filter survived a mutant |
| `AwsClientsConfig`, `TariffClientConfig`, `ClockConfig` | §4.1 (endpoint, region, path-style), §3.2 (URL + timeouts from config), A.2/A.3 | none (0 %); `ClockConfig` mutant survived | everything |
| `ManifestController`, `ShipmentController`, `ProblemReportAdvice` | §2.1 status codes, ProblemReport, N1–N9 | `ShipmentControllerTest` (9), `ShipmentApiIntegrationTest` (4) | wrong-type (400) handler and `REQUEST_REJECTED` handler never ran, 415/405/404-path, empty body, `null` body, violations array |

Baseline numbers are in §4: 38 tests, 90.4 % line, 86.1 % branch, 81 % mutation score (67/83). The
coverage was already high because one end-to-end test runs most lines, but PIT showed 7 surviving and 9
uncovered mutants, and several requirements were only "run", never "checked".

## 2. Tests I added, per class

Legend for the technique column: **EP** equivalence partitioning, **BVA** boundary value analysis,
**MUT** written to kill a specific PIT mutant, **PROP** property-based (jqwik), **ORD** interaction-order
check with Mockito `InOrder`, **FI** fault injection (a mocked collaborator throws), **SPEC** direct
check of a spec example or rule, **CONC** concurrency.
"Pass" means it passed on the current code. "**Fails → BUG-n**" means it failed. I left it in the suite
with `@Disabled("BUG: …")` and it is listed in §3.

### `service/ChargeCalculatorTest` (+5)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `roundsDownJustBelowTheHalf` | §3.3 half-up rounding | BVA | The old test only had an exact .5. With 1.1245 → 1.12 I check the other side of the boundary, so `UP` or `CEILING` rounding would also be caught. | 1.12 | Pass |
| `alwaysReturnsTwoDecimals` | 2 dp in JSON and DynamoDB | BVA, MUT | A whole-number result must still be `10.00` (scale 2). `isEqualTo` on `BigDecimal` compares the scale, which `isEqualByComparingTo` ignores. | `10.00`, scale 2 | Pass |
| `surchargeAppliesToTheBaseFeeAsWell` | formula `(base + ppk×w)×(1+rate)` | EP, MUT | With a tiny weight the base fee dominates, so applying the surcharge only to `ppk×w` (a plausible coding mistake) gives 5.01 instead of 6.01. | 6.01 | Pass |
| `zeroSurchargeLeavesTheNetPrice` | formula, rate = 0 | BVA | Lower boundary of the surcharge, where `(1 + rate)` must be exactly 1. | 11.00 | Pass |
| `heavyParcelHasNoPrecisionLoss` | money in `BigDecimal` | EP | A large weight with three decimals, computed by hand (8012.959344 → 8012.96), so any `double` arithmetic would show. | 8012.96 | Pass |

### `service/ChargeCalculatorPropertyTest` (new, 5 properties × 1000 tries)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `chargeHasTwoDecimalsAndIsWithinHalfACentOfTheExactPrice` | §3.3 rounding | PROP | The examples pin a few values. This checks that for any tariff and weight the result has scale 2 and is the exact price rounded to the nearest cent. | always true | Pass |
| `roundedChargeIsNeverHalfACentBelowTheExactPrice` | half-*up* | PROP | Separates half-up from half-down/half-even: the exact price may never be ≥ 0.005 above the charge. | always true | Pass |
| `heavierParcelNeverCostsLess` | monotonic in weight | PROP | A metamorphic relation that needs no oracle. It would catch a sign error or a swapped operand. | always true | Pass |
| `surchargeNeverLowersThePrice` | `1 + rate`, not `1 - rate` | PROP | A metamorphic relation over the surcharge. | always true | Pass |
| `chargeIsNeverBelowTheBaseFee` | base fee always charged | PROP | A simple lower bound that holds for every valid tariff. | always true | Pass |

### `service/ManifestReaderTest` (new, 19)

I used a real Jackson `ObjectMapper` built by Spring's `Jackson2ObjectMapperBuilder` (same defaults as
Boot, e.g. unknown fields ignored) and a real Hibernate Validator. Mocking either one would test nothing.

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `validManifestIsReadAndUnknownFieldsAreIgnored` | §2.2 inbound shape, unknown fields | EP (valid class) | The valid partition. `carrierInternalNotes` must not fail parsing. | all fields mapped | Pass |
| `optionalFieldsMayBeMissing` | `name`, `originWarehouse` have no rule | EP | Shows I am not over-validating. | accepted | Pass |
| `missingOrBlankManifestNoIsRejected` | `manifestNo` present, not blank | EP, BVA | Absent and whitespace-only are different partitions of `@NotBlank`. | `manifestNo: must not be blank` | Pass |
| `missingCarrierIsRejected` | `carrier` present | EP | The rule had no test. | `carrier: must not be null` | Pass |
| `blankCarrierIdIsRejected` | N2 | EP | Direct unit check of the marker's N2. | violation on `carrier.carrierId` | Pass |
| `missingOrInvalidContactEmailIsRejected` | N3 | EP | Two invalid partitions: absent and malformed. | two different messages | Pass |
| `missingDispatchDateIsRejected` | `dispatchDate` present | EP | The rule had no test. | `dispatchDate: must not be null` | Pass |
| `dispatchDateThatIsNotAnIsoDateIsAWrongTypeNotAValidationFailure` | "a valid ISO date" | EP | A non-ISO date fails in Jackson, not the validator. This drives the separate `mismatched` handler. | `MismatchedInputException` | Pass |
| `missingOrEmptyParcelsAreRejected` | N4 | EP, BVA (size 0) | Size 0 is the lower boundary of `@NotEmpty`. | `parcels: must not be empty` | Pass |
| `nullParcelIsRejected` | `List<@NotNull ParcelDto>` | EP | Without this a `null` element would reach the service and throw an NPE (500). | violation at `parcels[1]` | Pass |
| `blankTariffCodeIsRejectedWithItsPosition` | `tariffCode` not blank | EP | Also checks the index in the property path. | `parcels[1].tariffCode: …` | Pass |
| `weightKgMustBeGreaterThanZero` | N5, `> 0` exclusive | BVA | On the boundary (0, 0.00), just below (−0.01), far below (−5) and null. | all rejected | Pass |
| `smallestPositiveWeightsAreAccepted` | `> 0` | BVA | Just above the boundary (0.01, 0.000001) plus exponent notation. | accepted | Pass |
| `everyViolationIsReportedSorted` | violations list | MUT | Kills the surviving `describe → ""` mutant and the sort. Six rules broken at once. | 6 messages, sorted | Pass |
| `truncatedJsonIsNotReadable` | N1 | EP | Must be a plain `JsonProcessingException` (→ `MALFORMED_MANIFEST`), not a mismatch. | `JsonProcessingException` | Pass |
| `jsonOfTheWrongShapeIsAWrongType` | wrong type → 400 | EP | An array body and a string weight. | `MismatchedInputException` | Pass |
| `emptyBodyIsNotReadable` | N1 | BVA (0 bytes) | The smallest possible body. | `MismatchedInputException` | Pass |
| `jsonNullBodyIsRejectedAsInvalid` | 400 for unreadable/invalid | EP (invalid) | The literal `null` is valid JSON but not a manifest. | 400-type exception | **Fails → BUG-1** |
| `carrierIdThatIsNotACanonicalUuidIsRejected` | §2 identifier format, S3 key | EP (invalid) | `carrierId` goes straight into the S3 key. | violation on `carrier.carrierId` | **Fails → BUG-4** |

### `service/ShipmentRegistrationServiceTest` (+10)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `stepsRunInTheOrderOfSpecSection40` | §4.0 fixed order | ORD | The spec makes the order a requirement. Before this, nothing failed if I priced before archiving. | check → S3 → tariffs in parcel order → put, no remove | Pass |
| `storedItemCopiesTheManifestAndTheClock` | §4.2 item, P3 | SPEC | Compares the whole `ShipmentItem` written to DynamoDB, so every attribute the marker reads is pinned. | equal item | Pass |
| `everyRegistrationGetsItsOwnCanonicalUuid` | §3.3 step 3 | EP | `shipmentRef` must be a fresh v4 UUID and never the `manifestNo`. | two different canonical UUIDs | Pass |
| `ratedParcelCarriesTheTariffValues` | §2.2 ParcelCharge | SPEC | The old tests only looked at `charge`. | Express fees on parcel 2 | Pass |
| `allParcelsUnratedStillRegisterWithAZeroTotal` | §3.4 | BVA (0 rated) | Tariff service completely down: registration must still complete with `0.00`. Scale 2 is asserted to kill the `setScale(2)` mutant. | 201-equivalent, total `0.00` | Pass |
| `parcelsKeepTheirPositionWhenOneInTheMiddleIsUnrated` | §3.4 "keeps its parcelNo" | EP | An UNRATED parcel in the middle shows `parcelNo` is the manifest position, not a counter of rated parcels. | 1,2,3 / RATED, UNRATED, RATED | Pass |
| `tariffServiceIsCalledOncePerParcelEvenForTheSameCode` | §3 "once per parcel" | SPEC | Documents that there is no caching across parcels. | 2 calls, total 16.50 | Pass |
| `failedIndexWriteRethrowsTheOriginalException` | §4.0 step 6 → 500 | FI | The same exception must reach the advice. | same instance | Pass |
| `failedArchiveWriteStopsBeforePricingAndIndexing` | §4.0 | FI | If S3 fails, nothing else may happen. | no tariff calls, no put | Pass |
| `failureWhilePricingRemovesTheArchivedManifest` | §4.0 "a failed registration produces neither" | FI | Pricing sits between the S3 write and the guarded put. | S3 object removed | **Fails → BUG-2** |

### `service/ShipmentRegistrationPropertyTest` (new, 2 properties)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `totalIsTheSumOfTheRatedChargesAndEveryParcelIsCounted` | §3.3 step 6, §3.4 | PROP | 200 random manifests of 1–20 parcels with codes TRF-1…TRF-600, so RATED and UNRATED mix. Checks `parcelNo`, rating, per-parcel charge, `parcelCount`, `totalCharge` (and scale) and the stored total. | always true | Pass |
| `oneRegistrationWritesOneObjectUnderTheSpecKeyAndOneItemPointingAtIt` | §4.0 "one object + one item", §4.1 key | PROP | Uses the real in-memory stores, not mocks. The key built inline in the service must equal `ManifestKeys.keyFor`. | always true | Pass |

### `service/ShipmentRegistrationConcurrencyTest` (new, 2)

I used the real in-memory repository behind a small wrapper whose `manifestExists` waits on a
`CyclicBarrier`. This forces the worst interleaving every time, so the result is deterministic and not
"flaky sometimes".

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `differentManifestsRegisteredAtTheSameTimeAllSucceed` | thread safety of the happy path | CONC | Control case: 4 parallel registrations of different manifests must all succeed with distinct refs and archived bytes. | 4 × 201 | Pass |
| `sameManifestRegisteredTwiceAtTheSameTimeIsStoredOnce` | §3.3 step 2 / N9 under concurrency | CONC | The duplicate check is check-then-act. | 1 success + 1 `DuplicateManifestException` | **Fails → BUG-3** |

### `service/ShipmentQueryServiceTest` (new, 10)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `findReturnsTheSummaryOfTheStoredItem` | P4 | EP | The class had no unit test. | summary fields | Pass |
| `findOfAnUnknownShipmentIsNotFound` | N6 | EP | Also pins the message used as `detail`. | `ShipmentNotFoundException` | Pass |
| `listByCarrierKeepsTheRepositoryOrder` | P6, oldest first | SPEC | The service must not re-order what the index returns. | older, newer | Pass |
| `listByCarrierWithoutShipmentsIsEmptyNotAnError` | P6 | BVA (0 items) | An unknown carrier is 200 `[]`, not 404. | empty | Pass |
| `manifestReturnsTheArchivedBytesUnderTheItemsKey` | P5 | SPEC | Must use the item's `manifestKey`. | `RAW` | Pass |
| `manifestOfAnUnknownShipmentIsNotFoundAndS3IsNotRead` | N7 | EP | No S3 call for an unknown ref. | 404, no archive calls | Pass |
| `manifestMissingFromS3IsNotFound` | P5 robustness | EP, coverage | The branch was uncovered: the item exists but the object is gone. | 404 | Pass |
| `deleteRemovesTheIndexItemFirstAndThenTheArchivedManifest` | documented deletion policy | ORD | My Javadoc promises "index first". This makes the promise executable. | get → remove item → remove object | Pass |
| `deleteOfAnUnknownShipmentIsNotFoundAndDeletesNothing` | N8 | EP | Uncovered branch. | 404, no deletes | Pass |
| `failedIndexDeleteLeavesTheArchivedManifestAlone` | deletion policy rationale | FI | Shows why the order matters: a failed DynamoDB delete never orphans the item. | S3 untouched | Pass |

### `mapper/ManifestMapperTest` (+4)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `recordCopiesEveryStoredFieldAndKeepsTheParcelOrder` | §2.2 ShipmentRecord | SPEC, MUT | Kills "field not copied" / "wrong getter" mutants on every field and checks the order. | all fields, order 1,2,3 | Pass |
| `recordWithoutParcelsHasAnEmptyList` | robustness | BVA (0) | The list must be empty, not null. | `[]` | Pass |
| `transitDaysIsNotPartOfTheInternalTariff` | §3.2 internal model | EP | Shows the external DTO does not leak into the domain. | equal `Tariff` | Pass |
| `ratingFollowsTheTariffNotTheCharge` | `RatedParcel.rating()` | EP | Both branches of the derived rating. | RATED / UNRATED | Pass |

### `client/RestTariffClientTest` (+7)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `timeoutGivesNoTariff` | §3.1 "timeout treated the same" | FI | The spec names timeouts explicitly. Simulated with a `SocketTimeoutException`. | empty | Pass |
| `otherClientErrorsGiveNoTariff` | "any other failure" | EP | 400, 401 and 503 are different partitions from 404/500. | empty | Pass |
| `emptySuccessBodyGivesNoTariff` | null body branch | EP | Runs the `tariffResponse == null` branch. | empty | Pass |
| `unreadableSuccessBodyGivesNoTariff` | "any other failure" | FI | A 200 with broken JSON must not abort the registration. | empty | Pass |
| `unknownResponseFieldsAreIgnored` | `@JsonIgnoreProperties` | EP | The real service may add fields. | mapped tariff | Pass |
| `tariffCodeIsEncodedAsOnePathSegment` | input from the manifest reaches a URL | EP (hostile) | `tariffCode` is user input. `TRF/../admin` must stay one encoded segment. | `/tariffs/TRF%2F..%2Fadmin` | Pass |
| `incompleteTariffGivesNoTariff` | §3.2 "no tariff" | EP (invalid 200) | A 200 without fees is not a usable tariff. | empty | **Fails → BUG-6** |

### `client/SimulationTariffClientTest` (+5) and `SimulationTariffClientPropertyTest` (new, 4)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `bothEndsOfTheCatalogAreKnown` | §3.1 TRF-1…TRF-500 | BVA | TRF-500 is the upper valid boundary. TRF-501 was already tested. | present, Economy 3.50/0.80 | Pass |
| `everyTierHasItsOwnSurcharge` | catalog | EP | Express and Freight were never checked. | tier values | Pass |
| `stepsWrapAroundAfterTenAndFive` | catalog formula | BVA, MUT | TRF-39/40 sit on the `% 10` and `% 5` wrap. | 12.90/0.80 then 3.00/0.80 | Pass |
| `codesThatDoNotMatchTheFormatExactlyAreUnknown` | "any other code is unknown" | EP | Lower case, missing digits, spaces, Arabic-Indic digits. | all empty | Pass |
| `hugeCodeNumberIsUnknownNotAnError` | `TariffClient` contract | BVA (int overflow) | `\d+` allows more digits than `int` holds. | empty | **Fails → BUG-5** |
| `everyCodeInTheCatalogIsKnownWithItsTier` | catalog | PROP | Every n in 1..500 is known with tier `n % 4`. | always | Pass |
| `feesStayInsideTheirBand` | catalog | PROP | Fees stay within the documented min/max and keep scale 2. | always | Pass |
| `codesAboveTheCatalogAreUnknown` | catalog | PROP | 501…1,000,000. | always empty | Pass |
| `zeroAndLeadingZerosOfZeroAreUnknown` | catalog | PROP, BVA | `TRF-0`, `TRF-000…` all map to n = 0. | always empty | Pass |

### `repository/DynamoShipmentRepositoryTest` (+7)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `getUsesTheConfiguredTableAndOnlyThePartitionKey` | §4.2 GetItem | SPEC | The table name and key shape were never asserted for `get`. | table + `shipmentRef` only | Pass |
| `manifestExistsIsFalseWhenTheIndexHasNoMatch` | duplicate check | MUT, BVA (count 0) | Kills the 2 surviving mutants (`> 0` → `>= 0`, `return true`). | false | Pass |
| `manifestExistsAsksTheTableForAtMostOneItem` | App. D | MUT | Pins `limit(1)`, the table and the key condition. | as asserted | Pass |
| `listByCarrierOfACarrierWithoutShipmentsIsEmpty` | P6 | BVA (0 items) | Empty page through the real paginator. | empty | Pass |
| `totalChargeKeepsItsTrailingZeroThroughPutAndGet` | §4.2 `N` attribute | EP | `16.90` must not become `16.9` or `1.69E+1` (`toPlainString`). | `"16.90"` both ways | Pass |
| `zeroTotalAndLargeTotalAreWrittenAsPlainNumbers` | §4.2 | BVA | 0.00 (all UNRATED) and 1E+7, where `toString()` would give exponent notation. | `"0.00"`, `"10000000.00"` | Pass |
| `failuresOfTheClientAreNotSwallowed` | §4.0 step 6 depends on it | FI | The clean-up only runs if `put` throws. | `DynamoDbException` | Pass |

### `repository/S3ManifestArchiveTest` (+4), `ManifestKeysTest` (new, 3), `InMemoryRepositoriesTest` (new, 4)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `fetchReadsTheKeyFromTheConfiguredBucket` | §4.1 GetObject | SPEC | The fetch request itself was never inspected. | bucket + key | Pass |
| `otherS3FailuresOnFetchAreNotTurnedIntoNotFound` | §4.1 only NoSuchKey → empty | EP | A 503 must not be reported as 404. | `S3Exception` | Pass |
| `archiveKeepsNonAsciiBytesUnchanged` | §4.1 exact bytes | EP | UTF-8 multi-byte content and the content length. | identical bytes | Pass |
| `failedPutIsNotSwallowed` | §4.0 | FI | A failed archive must abort the registration. | `S3Exception` | Pass |
| `keyFollowsTheSpecLayout` | §4.1 | SPEC | The class was 0 % covered. | spec example key | Pass |
| `canonicalUuidsGiveExactlyThreeSegments` | §4.1 | EP | Valid IDs give 3 path segments. | 3 segments | Pass |
| `keyIsBuiltVerbatimSoTheCallerMustValidateTheIds` | S3 key input | EP (hostile) | Documents that `keyFor` escapes nothing, which is why BUG-4 matters. | `..` and extra `/` kept | Pass |
| `carrierListingIsOldestFirstAndOnlyThatCarrier` | double behaves like the GSI | MUT | Kills the surviving filter mutant. The API test depends on this double. | a, b, c | Pass |
| `manifestExistsOnlyForAStoredManifestNo` | double behaves like manifest-index | EP | true / false / false after remove. | as asserted | Pass |
| `archivedBytesCannotBeChangedFromOutside` | double behaves like S3 | EP | Defensive copies in and out. | original bytes | Pass |
| `removingAMissingKeyIsNotAnError` | `ManifestArchive.remove` contract | EP | Interface Javadoc rule. | no exception | Pass |

### `config/AwsClientsConfigTest` (new, 3), `TariffClientConfigTest` (new, 3), `ClockConfigTest` (new, 1)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `s3ClientUsesTheConfiguredEndpointRegionAndCredentials` | §4.1, A.2/A.3 | SPEC | 0 % covered before. Catches a hard-coded endpoint or region. | values from properties | Pass |
| `s3ClientAddressesBucketsByPathForLocalStack` | §4.1 path-style | SPEC | Without `forcePathStyle` LocalStack fails. Checked with `S3Utilities.getUrl`, no network. | `http://localstack:4566/<bucket>/<key>` | Pass |
| `dynamoClientUsesTheConfiguredEndpointAndRegion` | A.2 | SPEC | Same for DynamoDB. | values from properties | Pass |
| `callsTheConfiguredBaseUrl` | §3.2 URL from config | integration (real HTTP, local stub) | The real `RestClient` built by my config, not a mock. | tariff | Pass |
| `slowTariffServiceEndsAsNoTariffAfterTheConfiguredTimeout` | §3.2 timeouts from config | integration, MUT | The stub sleeps 3 s with a 300 ms timeout. Kills the "`setReadTimeout` removed" mutant. | empty in < 2.5 s | Pass |
| `unreachableTariffServiceIsNoTariff` | §3.1 transport error | FI | A closed port means connection refused. | empty | Pass |
| `clockIsTheSystemClockInUtc` | `registeredAt` ends in `Z` | MUT | Kills the surviving `clock() → null` mutant. | UTC, ≈ now | Pass |

### `controller/ShipmentControllerTest` (+12)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `invalidManifestIs400WithTheViolationsAndNothingIsRegistered` | N5, ProblemReport | SPEC, MUT | Asserts `detail`, `path` and `violations[0]`, which kills the `violations() → []` mutant. | 400 `VALIDATION_FAILED` | Pass |
| `wrongFieldTypeIs400ValidationFailed` | wrong-type handler | coverage | `mismatched` handler was never run. | 400 + path in violations | Pass |
| `problemReportWithoutViolationsOmitsTheField` | `@JsonInclude(NON_EMPTY)` | SPEC | The spec's 404 sample has no `violations`. | field absent | Pass |
| `nonJsonContentTypeIs415RequestRejected` | §2 "accept application/json" | EP | `rejected` handler was never run. | 415 | Pass |
| `wrongMethodIs405RequestRejected` | same handler | EP | | 405 | Pass |
| `unknownPathIs404RequestRejected` | same handler | EP | Distinguishes a bad path from an unknown shipment. | 404 `REQUEST_REJECTED` | Pass |
| `unknownManifestIs404` | N7 | SPEC | | 404 | Pass |
| `deleteOfAnUnknownShipmentIs404` | N8 | SPEC | | 404 | Pass |
| `carrierWithoutShipmentsIsAnEmptyList` | P6 | BVA | | `[]` | Pass |
| `internalErrorDoesNotLeakTheExceptionMessage` | 500 `INTERNAL_ERROR` | EP | Internal details (table names) must not reach the client. | fixed detail text | Pass |
| `emptyBodyIs400` | N1 | BVA (0 bytes) | | 400 | **Fails (500) → BUG-1** |
| `jsonNullBodyIs400` | N1 / §2.2 | EP | | 400 | **Fails (500) → BUG-1** |

### `controller/ShipmentApiIntegrationTest` (+9, system level)

| Test | Requirement / behaviour | Technique | Why I needed it | Expected | Outcome |
|---|---|---|---|---|---|
| `unknownTariffIsRegisteredAsUnratedAndLeftOutOfTheTotal` | P7, §3.4 | SPEC (end-to-end) | Appendix F requires the pricing-failure path to be tested. The old API test had only RATED parcels. | 201, UNRATED nulls, total 8.25 | Pass |
| `carrierShipmentsAreListedOldestDispatchDateFirst` | P6, §2.1 | SPEC | Registered out of order (Nov, Dec, Oct). The old test only used `hasItem`. | Oct, Nov, Dec | Pass |
| `carrierWithoutShipmentsIsAnEmptyList` | P6 | BVA | | `[]` | Pass |
| `rejectedManifestsLeaveNothingBehind` | Appendix B "counts unchanged" for N4/N9 | SPEC | Mirrors the marker's before/after counting. | exactly 1 shipment | Pass |
| `deletedShipmentIsGoneEverywhere` | P8, P9, deletion policy | SPEC | After delete: no item, no manifest, not listed, second delete 404. | as asserted | Pass |
| `deletedManifestNoCanBeRegisteredAgainWithANewReference` | duplicate check uses live data | EP | Delete removes the item from `manifest-index` too. | 201 with a new ref | Pass |
| `unknownShipmentReferenceIs404OnEveryEndpoint` | N6, N7, N8 | SPEC | The spec's exact sample ref, `detail` and `path`. | 404 × 3 | Pass |
| `malformedAndWrongTypeBodiesAre400` | N1 | EP | Through the real reader and advice. | 400 × 2 | Pass |
| `carrierIdThatWouldEscapeTheS3PrefixIsRejected` | §2 ID format, §4.1 key | EP (hostile) | End-to-end form of BUG-4. | 400 | **Fails (201) → BUG-4** |

## 3. Bugs found (not fixed: production code is untouched)

For each one I removed `@Disabled` and ran the test, then confirmed the failure and the root cause from the
stack trace or log (`junit.jupiter.conditions.deactivate=org.junit.*DisabledCondition`).

| # | Test(s) | Symptom | Likely cause |
|---|---|---|---|
| BUG-1 | `ShipmentControllerTest.emptyBodyIs400`, `.jsonNullBodyIs400`, `ManifestReaderTest.jsonNullBodyIsRejectedAsInvalid` | `POST /dispatch/manifests` with an empty body or the body `null` answers **500 INTERNAL_ERROR**. The spec (§2.2, N1) wants 400 for an unreadable or invalid manifest. | Empty body: Spring throws `HttpMessageNotReadableException` ("Required request body is missing"), and `ProblemReportAdvice` has no handler for it, so the catch-all runs. Body `null`: `objectMapper.readValue` returns `null`, and `validator.validate(null)` throws `IllegalArgumentException: HV000116` in `ManifestReader.read`. No S3/DynamoDB write happens in either case, so the "nothing written" rule still holds. Only the status is wrong. |
| BUG-2 | `ShipmentRegistrationServiceTest.failureWhilePricingRemovesTheArchivedManifest` | If pricing throws after the manifest was archived, the request ends in 500 but the **S3 object stays**. That is an orphaned manifest, against §4.0 ("a failed registration produces neither"). | In `ShipmentRegistrationService.register` only `shipments.put` is inside the `try/catch` that calls `archive.remove`. The pricing loop runs between `archive.archive` and that `try`. It is triggered by BUG-6 (a tariff with null fees makes `ChargeCalculator` throw an NPE), or by any other runtime exception in the loop. |
| BUG-3 | `ShipmentRegistrationConcurrencyTest.sameManifestRegisteredTwiceAtTheSameTimeIsStoredOnce` | Two concurrent POSTs with the same `manifestNo` both get **201**. Two items and two S3 objects are stored (expected 1 + one 409). | The duplicate check is check-then-act: `manifestExists` (a GSI Query) and then `put`, with no conditional write, lock or idempotency key. GSIs are also eventually consistent, so on real DynamoDB the window is wider than in memory. |
| BUG-4 | `ManifestReaderTest.carrierIdThatIsNotACanonicalUuidIsRejected`, `ShipmentApiIntegrationTest.carrierIdThatWouldEscapeTheS3PrefixIsRejected` | `carrierId` values like `..`, `../other-carrier` or `a/b` are accepted (**201**). The S3 key becomes `manifests/../<ref>.json` or gains extra segments, outside the `manifests/{carrierId}/` layout. | `CarrierDto.carrierId` only has `@NotBlank`. §2 says identifiers are canonical UUID strings, but there is no `@Pattern`/UUID check, and the key is built by plain string concatenation. (Partly a spec-reading question: the §2.2 validation table only lists "present, not blank". I still count it as a defect because the ID ends up in a storage key.) |
| BUG-5 | `SimulationTariffClientTest.hugeCodeNumberIsUnknownNotAnError` | `findTariff("TRF-99999999999")` throws **`NumberFormatException`** instead of returning empty. In simulation mode a manifest with such a code would give 500 after the S3 write and, through BUG-2, leave an orphan. | The regex `TRF-(\d+)` accepts any number of digits, and `Integer.parseInt` overflows. (This class came with the template, but it is still production code in simulation mode.) |
| BUG-6 | `RestTariffClientTest.incompleteTariffGivesNoTariff` | A 200 response without `baseFee`/`pricePerKg`/`fuelSurchargeRate` becomes a `Tariff` with null fees instead of "no tariff". | `RestTariffClient` only checks for a null body. `ManifestMapper.toTariff` copies nulls, and `ChargeCalculator` then throws an NPE, which leads to BUG-2. §3.2 says any failure must become an UNRATED parcel. |

## 4. Metrics before and after

Measured on the same machine (JDK 23, Maven 3.9) with `mvn clean verify` (JaCoCo) and
`mvn test-compile org.pitest:pitest-maven:mutationCoverage` (PIT 1.17.4, `DEFAULTS` mutators, all
`de.campusshop.dispatch.*` classes). "Before" is my original 38 tests with the same tooling added to the pom.

| Metric | Before | After |
|---|---|---|
| Test classes | 9 | 20 (incl. 3 jqwik property classes) |
| Tests | 38 (38 pass) | 157: **148 pass, 0 fail, 9 `@Disabled` BUG tests** (all 9 fail when re-enabled) |
| Line coverage (JaCoCo) | 90.4 % (310/343) | **99.4 %** (341/343) |
| Branch coverage (JaCoCo) | 86.1 % (31/36) | **100 %** (36/36) |
| Mutants generated | 83 | 83 |
| Killed / survived / no coverage | 67 / 7 / 9 | **81 / 2 / 0** |
| Mutation score (killed / all) | 80.7 % | **97.6 %** |
| Test strength (killed / covered) | 90.5 % | 97.6 % |
| Classes at 0 % line coverage | `AwsClientsConfig`, `TariffClientConfig`, `ManifestKeys` | none |

The 7 surviving and 9 uncovered mutants from the baseline, and the test that now kills each one:

| Mutant (baseline) | Status before | Killed by |
|---|---|---|
| `DynamoShipmentRepository.manifestExists` `> 0` → `>= 0` | survived | `manifestExistsIsFalseWhenTheIndexHasNoMatch` |
| `DynamoShipmentRepository.manifestExists` → `return true` | survived | same |
| `InMemoryShipmentRepository.listByCarrier` filter → `true` | survived | `carrierListingIsOldestFirstAndOnlyThatCarrier` |
| `ManifestReader.describe` → `""` | survived | `everyViolationIsReportedSorted` and the other exact-message tests |
| `ManifestValidationException.violations` → empty list | survived | `invalidManifestIs400WithTheViolationsAndNothingIsRegistered` |
| `ClockConfig.clock` → `null` | survived | `clockIsTheSystemClockInUtc` |
| `RestTariffClient` line 43 `== null` removed | survived | **still survives** (see §5) |
| `ProblemReportAdvice.mismatched` / `.rejected` → `null` | no coverage | `wrongFieldTypeIs400ValidationFailed`, `nonJsonContentTypeIs415RequestRejected` |
| `AwsClientsConfig` ×3, `ManifestKeys` ×1 | no coverage | `AwsClientsConfigTest`, `ManifestKeysTest` |
| `TariffClientConfig` ×3 | no coverage | `TariffClientConfigTest` kills 2. `setConnectTimeout` removed **still survives** (see §5) |

## 5. Known gaps and why they remain

- **Two surviving mutants.**
  - `RestTariffClient` `if (tariffResponse == null)` removed: I believe this is an *equivalent mutant*.
    Without the check, `mapper.toTariff(null)` throws a `NullPointerException`, which the `catch
    (RuntimeException)` turns into `Optional.empty()`, so the observable result is the same. Only the log line
    differs, and I did not want tests that assert on log output.
  - `TariffClientConfig` `setConnectTimeout(...)` removed: killing it needs a connect that hangs (for
    example a non-routable IP). Whether that hangs or is refused at once depends on the network and OS, so the
    test would be flaky. The read timeout *is* tested with a real slow server.
- **`DispatchApplication.main` (2 lines)** is not covered. The `@SpringBootTest` starts the context without
  calling `main`, and testing it adds nothing.
- **No test against real S3/DynamoDB (LocalStack/Testcontainers).** I kept my existing approach: mocked SDK
  clients for the adapters, in-memory doubles for the end-to-end flow. So real GSI behaviour (eventual
  consistency, real pagination, key-condition syntax accepted by DynamoDB) is not proven by the suite. I
  cover that with `dry_run.sh` against LocalStack, which runs by hand and not inside `mvn verify`. The
  `InMemoryRepositoriesTest` at least checks that the doubles behave like the stores where the API relies on it.
- **The real tariff service is never called** (Appendix F forbids it). `TariffClientConfigTest` uses a local
  JDK `HttpServer` stub instead, so the real HTTP stack, URL and timeout are still exercised.
- **The concurrency bug is shown only against the in-memory repository.** On DynamoDB the window is wider
  (GSI reads are eventually consistent), but reproducing that needs LocalStack and real timing.
- **Bug tests are `@Disabled`.** They document the defects but do not run in CI, so they cannot catch a
  regression until the bug is fixed and the annotation is removed. I chose this over failing tests so that
  JaCoCo and PIT (which need a green suite) still run.
- **Not tested because the behaviour is unspecified:**
  - trailing data after the JSON object (Jackson accepts `{…} xyz` by default, and the extra bytes are archived);
  - `TRF-01` (leading zero), which the simulation accepts as TRF-1 under the code `TRF-01`. I do not know what
    the reference service does;
  - a DynamoDB item with missing attributes, which only my own code writes;
  - `delete` when the S3 delete fails after the item is gone. The documented policy accepts this (500 and an
    unreferenced object), and I only tested the opposite order failure.
- **Not in scope:** load/performance, security beyond input handling (the endpoints are open by spec),
  and PIT's `STRONGER`/`ALL` mutator groups. I used `DEFAULTS` for a fair before/after comparison.

## How to reproduce

```bash
mvn clean verify                                              # tests + JaCoCo -> target/site/jacoco/index.html
mvn test-compile org.pitest:pitest-maven:mutationCoverage     # PIT -> target/pit-reports/index.html
# run the 9 bug tests with @Disabled switched off:
mvn surefire:test -Djacoco.skip=true "-Djunit.jupiter.conditions.deactivate=org.junit.*DisabledCondition" \
  "-Dtest=RestTariffClientTest#incompleteTariffGivesNoTariff,SimulationTariffClientTest#hugeCodeNumberIsUnknownNotAnError,ShipmentApiIntegrationTest#carrierIdThatWouldEscapeTheS3PrefixIsRejected,ShipmentControllerTest#emptyBodyIs400+jsonNullBodyIs400,ManifestReaderTest#jsonNullBodyIsRejectedAsInvalid+carrierIdThatIsNotACanonicalUuidIsRejected,ShipmentRegistrationConcurrencyTest#sameManifestRegisteredTwiceAtTheSameTimeIsStoredOnce,ShipmentRegistrationServiceTest#failureWhilePricingRemovesTheArchivedManifest"
# -> Tests run: 9, Failures: 8, Errors: 1
```
