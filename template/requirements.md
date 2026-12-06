# Requirements catalogue

Test basis: ILP CW2 specification v3. Requirements marked *derived* are not stated in the specification; each has a justification at the end of this document.

Types: correctness, safety, liveness, security, robustness (functional); measurable quality attributes; qualitative attributes.
Level column represents the type of testing planned for each requirement and U represents Unit, I Integration and S System tests.

Technique names the test technique chosen for each requirement (EP is equivalence partitioning, BVA is boundary value analysis).

| ID | Requirement | Type | Level | Source | Technique |
|---|---|---|---|---|---|
| R1 | If a manifest breaks any validation rule, the system rejects it with 400 VALIDATION_FAILED and stores nothing. The rules are a non-blank manifestNo, a carrier object with a non-blank carrierId and a valid contactEmail, at least one parcel, a non-empty tariffCode, and a weightKg that is present and greater than 0. | Safety | U, S | §2.2 | EP, BVA |
| R2 | If the request body is not valid JSON, the system rejects it with 400 MALFORMED_MANIFEST and stores nothing. | Robustness | U, S | §2.2, App. E | EP |
| R3 | If a manifest with the same manifestNo was already registered, the system rejects it with 409 and stores nothing. | Safety | U, I, S | §3.3 | Mocks, concurrency testing |
| R4 | When a manifest is accepted, the system stores the exact request body in S3, byte for byte. | Correctness | I | §4.1 | Integration with stubs |
| R5 | Extra fields that the specification does not define are accepted and kept in the stored copy. | Correctness | I | §4.1 | Integration with stubs |
| R6 | When a manifest is accepted, the system creates a shipment record in DynamoDB. | Correctness | I | §4 | Integration with stubs |
| R7 | Parcels are numbered from 1 in the order they appear in the manifest, and parcelCount equals the number of parcels. | Correctness | U | §2.2 | Mocks |
| R8 | The shipment's totalCharge is the sum of the charges of all priced parcels. Unpriced parcels add nothing. | Correctness | U | §3.3 | EP, mocks |
| R9 | GET /shipments/{ref} returns the shipment summary. If no shipment has that reference, it returns 404 SHIPMENT_NOT_FOUND. | Correctness, robustness | U, S | §2.1 | End-to-end API |
| R10 | GET /carriers/{id}/shipments returns every shipment of that carrier, oldest dispatchDate first, even when the database returns results in several pages. | Correctness | I, S | §2.1, §4.2 | Integration with stubs, end-to-end API |
| R11 | GET on a shipment's manifest returns exactly the bytes that were stored. | Correctness | I | §4.1 | Integration with stubs |
| R12 | GET on the manifest of an unknown shipment returns 404. | Robustness | U, S | §2.1 | EP, end-to-end API |
| R13 | DELETE /shipments/{ref} removes both the stored manifest and the database record and returns 204. After that, every GET for that reference returns 404. | Safety | U, I, S | §2.1 | Mocks, end-to-end API |
| R14 | carrierId, manifestNo and shipment references must be valid UUIDs. Anything else is rejected with 400, so user input can never change where files are stored in S3. | Security | U, S | §2 | EP, BVA |
| R15 | A parcel's charge is (baseFee + pricePerKg × weightKg) × (1 + fuelSurchargeRate), rounded half-up to 2 decimal places. | Correctness | U | §3.3 | EP, BVA |
| R16 | If the tariff service returns 404, returns a server error, returns invalid JSON or does not answer in time, the parcel is marked UNRATED and the registration still succeeds with 201. | Robustness | U, I, S | §3.4 | Stubs that simulate failures |
| R17 | The tariff service is called exactly once for each parcel. | Correctness | U | §3 | Mocks |
| R18 | Each call to the tariff service is cut off after 2000 ms. So a manifest of n parcels finishes within n × 2 s + 1 s even if the tariff service never answers. | Measurable (performance) | I, S | §3.4, derived bound | Stubs that simulate failures, timing test |
| R19 | Validation and the duplicate check happen before anything is stored. The number of manifests in S3 always equals the number of records in DynamoDB. | Safety | U, I | §4.0 | Integration with stubs |
| R20 | If saving to DynamoDB fails after the manifest was saved to S3, the system deletes the S3 copy and returns 500 INTERNAL_ERROR. | Safety | U, I | §4.0 | Stubs that simulate failures |
| R21 | Manifests are stored in S3 under manifests/{carrierId}/{shipmentRef}.json. | Correctness | U | §4.1 | Mocks |
| R22 | After the container starts, the health endpoint reports UP within 30 s. | Measurable (availability) | S | derived | Timing test |
| R23 | After any failed request, the service keeps working and accepts the next request normally. | Liveness | S | derived | End-to-end API |
| R24 | With the external services stubbed, 95% of POST requests with 10 parcels finish within 200 ms. | Measurable (performance) | S | derived | Statistical performance testing |
| R25 | Error responses never show stack traces or secrets, and always contain a fixed error code. | Security, usability | U, S | App. E | Inspection, end-to-end API |
| R26 | Controllers never call AWS or the tariff service directly. All outside access goes through the service layer. | Qualitative (maintainability) | U | §1, §4.3 | Inspection |
| R27 | Registrations, unpriced parcels, clean-ups and deletions are logged together with the shipment reference. | Qualitative (observability) | U, I | App. E | Mocks, inspection |

## Derived requirements

R18. The 2000 ms timeout per tariff call is in the spec. Calls run one after another,
so n parcels wait at most n x 2 s, plus 1 s for the rest of the request.

R22. The marker starts the container and polls health, so start-up must be bounded.
My app starts in about 2.08 s, so 30 s leaves a safe margin and still catches a hung start.

R23. One bad request must not block later ones. The spec does not say this, but a
service that stops working after an error is not usable.

R24. With stubbed services all work is in memory, so 200 ms is a safe budget well under
the 1 s limit for responsive systems (Nielsen). I use p95 because averages hide slow
requests. This is checked with measured data in LO4.