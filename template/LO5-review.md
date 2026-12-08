# Code review

**Purpose.** For LO5 5.1. The review of `main` at commit `addca39`, the checklist used, the issues found and how manual inspection compares with static analysis. Line numbers refer to that commit.

## 1. Techniques

| Technique | How I applied it | Why it fits |
|---|---|---|
| Checklist-based inspection (Y&P Ch. 18) | Read three risky classes line by line against the checklist in section 3 | Most of my bugs are about behaviour across steps (archive, price, save, clean up). A checklist asks the same questions of every step |
| Static analysis, SpotBugs 4.10.5.0 and FindSecBugs 1.14.0 (Ch. 19) | Every push in the CI fast job, effort Max, threshold Low, build fails on High only | Covers all classes at no cost per change and finds bytecode patterns a reader skips |

## 2. Classes reviewed

| Class | Why I chose it |
|---|---|
| `ShipmentRegistrationService` | S3, DynamoDB and the tariff service meet in one method. Bugs 2, 3, 4 and 7 sit in `register` |
| `RestTariffClient` | The only network call to an outside service. Its error handling carries all of R16 |
| `DiscountService` (with `Discount`) | The newest and least used code, with the same tariff failure modes |

The other classes are thin or already well covered by tests and mutation testing, so they had static analysis only.

## 3. Checklist

| Criterion | Question asked of each method |
|---|---|
| Correctness | Does the result match the requirement for every input partition, including the boundaries? |
| Error handling | If this call throws or never answers, is everything done before it undone, and does the client get the right status? |
| Concurrency | Is any check followed by an action that another request could change in between? |
| Input validation | Can a user-supplied value reach storage, a path or a log line without being checked? |
| Observability | If this fails in production, does the log say what failed, why, and for which shipment? |
| Readability | Is the same logic written in more than one place, and does the code say what it does? |

## 4. Issues found

**Severity.** High means wrong stored data or a security hole. Medium means a wrong response or a failure that cannot be diagnosed. Low means maintainability or a minor gap.

| ID | Location | Criterion | Issue | Sev. | Linked bug or test |
|---|---|---|---|---|---|
| I1 | `ShipmentRegistrationService.register` L124-130 | Error handling | When DynamoDB saves the record but the reply is lost, the code deletes the manifest and returns 500. The record stays, so GET gives 200, the manifest 404 and a retry 409 | High | BUG 7, R19, R20. `lostDynamoDbReplyKeepsS3AndDynamoDbInSync` (@Disabled) |
| I2 | `register` L80, L88-91 | Error handling | Only `put` is inside the try. Anything that throws between archiving and saving leaves an orphan in S3, for example a tariff without fees | High | BUG 2, BUG 6, R19. Two @Disabled tests |
| I3 | `register` L73-75, L125 | Concurrency | Duplicate check and write are separate steps and `put` has no condition, so two equal manifestNo can both pass | High | BUG 3, R3. `concurrentDuplicatesGiveOneSuccess` (@Disabled). Fixed for discounts (R34) with an atomic `compute` |
| I4 | `register` L79, `CarrierDto` | Input validation | carrierId is only `@NotBlank` and goes into the S3 key, so `..` gives `manifests/../{ref}.json` | High | BUG 4, R14. `pathTraversalCarrierIdIsRejected` (@Disabled) |
| I5 | `register` L127-128 | Error handling, observability | If `archive.remove` throws during clean-up, the DynamoDB cause and the error log are lost | Medium | R20, R27. No test |
| I6 | `RestTariffClient.findTariff` L52-63 | Observability | Failure lines have no shipment reference, so under load they cannot be matched to a shipment | Medium | R27. Log tests check the reason only |
| I7 | `findTariff` L61-63 | Observability | The final catch logs `BAD_RESPONSE` without the exception | Low | R16 |
| I8 | `DiscountService.apply` L270-272 | Error handling | A tariff outage gives 404 TARIFF_NOT_FOUND for a tariff that exists | Medium | R33, R35. Only the real 404 is tested |
| I9 | `effectiveTariff` L137-152, `Discount.discountedCharge` | Correctness | The discount is taken from the frozen original. If the live fee drops, the "discount" costs more. Confirmed with live fee 2.00, charged 4.00 | Medium | R29, R31. Property tests compare with the frozen original, so they pass |
| I10 | `DiscountService.apply` L265-268 | Input validation | Only the window length is checked. A window that ended a month ago gives 201 | Low | R30. No test |
| I11 | Discount controller, service and repository | Correctness | Discounts exist in the `inmemory` profile only. A known scope limit | Low | R28 |
| I12 | `register` L79, `ManifestKeys.keyFor` | Readability | The S3 key is built inline and `ManifestKeys` is never called, so it shows as uncovered in JaCoCo and PIT | Low | R21 |

**Totals.** 12 issues, 4 High, 4 Medium, 4 Low.

## 5. Suggested fixes, in order of value

| Issues | Fix |
|---|---|
| I2, I5 | One try with clean-up around everything after archiving |
| I1 | Check whether the record exists before deleting the manifest |
| I3 | Conditional write on a manifestNo key |
| I4 | Validate carrierId as a UUID |
| I6 | Put the shipment reference in the MDC |
| I8 | Return 503 when the tariff service fails during a discount request |
| I9 | Needs a specification decision first. If "never raises" means the live price, charge the lower of the two |

## 6. Static analysis results

34 findings, 0 High, 19 Medium, 15 Low, so the gate passes. Full list in spotbugs-findings.md.

| Bug type | Count | Real issue? |
|---|---|---|
| EI_EXPOSE_REP2 / EI_EXPOSE_REP | 13 + 3 | Mostly noise for Spring beans. Real for records that keep a caller's list, but no code changes those lists |
| CRLF_INJECTION_LOGS | 10 | Real, low impact. A newline in a tariff code or reference could forge a log line |
| SPRING_ENDPOINT | 6 | Informational, lists the public endpoints |
| BC_UNCONFIRMED_CAST | 1 | False positive |
| THROWS_METHOD_THROWS_RUNTIMEEXCEPTION | 1 | Style, the rethrow at L129 |

In the three reviewed classes SpotBugs reported 11 findings. None of them is one of I1 to I12.

## 7. Inspection compared with static analysis

| | Checklist inspection | SpotBugs and FindSecBugs |
|---|---|---|
| Scope | 3 classes | All 50 main classes |
| Issues found | 12 (4 High) | 34 (0 High), about 11 worth acting on |
| Known bugs 1 to 7 found | 2, 3, 4, 6, 7 | None |
| Kind of fault | Behaviour across steps (ordering, clean-up, races) | Single bytecode patterns (log forging, exposed fields) |
| Cost | Hours, once | Seconds, every push |

The two sets do not overlap, so I keep both. SpotBugs runs on every change and inspection is used on the risky classes. BUG 4 is missed by FindSecBugs because it checks file paths, not S3 keys.

## 8. Limits

| Limit | What would reduce it |
|---|---|
| I was the only reviewer and wrote the code | Peer review or a walkthrough |
| 3 of 50 classes inspected | Extend the checklist to the storage classes |
| Severities are my own judgement | Agree them with a second reviewer |
| Default SpotBugs detectors only | A custom detector for S3 keys built from request data |
