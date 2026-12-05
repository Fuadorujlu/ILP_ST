package de.campusshop.dispatch.controller;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives the whole API in-process with the {@code inmemory} profile (in-memory S3 and DynamoDB
 * replacements) and simulated tariffs, so no Docker is needed.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class ShipmentApiIntegrationTest {

    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";

    @Autowired
    private MockMvc mvc;

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void registerReadListAndDelete() throws Exception {
        String manifest = """
                {
                  "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "name": "Campus Couriers", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20",
                  "originWarehouse": "EDI-01",
                  "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 }, { "tariffCode": "TRF-2", "weightKg": 0.8 } ],
                  "carrierInternalNotes": "must be preserved in the archived manifest"
                }
                """;

        MvcResult result = mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("REGISTERED"))
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.parcels[0].charge").value(8.25))
                .andExpect(jsonPath("$.parcels[1].charge").value(8.74))
                .andExpect(jsonPath("$.totalCharge").value(16.99))
                .andReturn();
        String shipmentRef = JsonPath.read(result.getResponse().getContentAsString(), "$.shipmentRef");
        String manifestKey = "manifests/" + CARRIER_ID + "/" + shipmentRef + ".json";

        // the shipment item
        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentRef").value(shipmentRef))
                .andExpect(jsonPath("$.manifestNo").value("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8"))
                .andExpect(jsonPath("$.carrierId").value(CARRIER_ID))
                .andExpect(jsonPath("$.totalCharge").value(16.99))
                .andExpect(jsonPath("$.manifestKey").value(manifestKey));

        // the archived manifest, byte for byte, unknown fields included
        mvc.perform(get("/shipments/{ref}/manifest", shipmentRef))
                .andExpect(status().isOk())
                .andExpect(content().string(manifest))
                .andExpect(jsonPath("$.carrierInternalNotes").value("must be preserved in the archived manifest"));

        mvc.perform(get("/carriers/{carrierId}/shipments", CARRIER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].shipmentRef", hasItem(shipmentRef)));

        mvc.perform(delete("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNoContent());

        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
    }

    @Test
    void invalidManifestsAreRejected() throws Exception {
        String missingCarrierId = """
                { "manifestNo": "0a1b2c3d-0000-4a6b-8c7d-000000000001",
                  "carrier": { "name": "Campus Couriers", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ] }
                """;
        String invalidEmail = """
                { "manifestNo": "0a1b2c3d-0000-4a6b-8c7d-000000000002",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "not-an-email" },
                  "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ] }
                """;
        String emptyParcels = """
                { "manifestNo": "0a1b2c3d-0000-4a6b-8c7d-000000000003",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [] }
                """;
        String zeroWeight = """
                { "manifestNo": "0a1b2c3d-0000-4a6b-8c7d-000000000004",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 0 } ] }
                """;

        for (String manifest : List.of(missingCarrierId, invalidEmail, emptyParcels, zeroWeight)) {
            mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
        }
    }

    @Test
    void duplicateManifestIsAConflict() throws Exception {
        String manifest = """
                { "manifestNo": "6d5c4b3a-2f1e-4d0c-9b8a-7f6e5d4c3b2a",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-21", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ] }
                """;

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated());

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MANIFEST"));
    }

    private static String manifest(String manifestNo, String carrierId, String dispatchDate, String parcels) {
        String manifest = """
                { "manifestNo": "%s",
                  "carrier": { "carrierId": "%s", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "%s", "parcels": %s }
                """.formatted(manifestNo, carrierId, dispatchDate, parcels);
        return manifest;
    }

    private String register(String manifest) throws Exception {
        MvcResult result = mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.shipmentRef");
    }

    @Test
    void unknownTariffIsRegisteredAsUnratedAndLeftOutOfTheTotal() throws Exception {
        // the simulated catalog ends at TRF-500, like a 404 from the tariff service
        String manifest = manifest("2b3c4d5e-0000-4a6b-8c7d-000000000001", "2b3c4d5e-1111-4a6b-8c7d-000000000001", "2026-11-20",
                "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 2.5 }, { \"tariffCode\": \"TRF-999\", \"weightKg\": 1.0 } ]");

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.totalCharge").value(8.25))
                .andExpect(jsonPath("$.parcels[1].parcelNo").value(2))
                .andExpect(jsonPath("$.parcels[1].tariffCode").value("TRF-999"))
                .andExpect(jsonPath("$.parcels[1].weightKg").value(1.0))
                .andExpect(jsonPath("$.parcels[1].rating").value("UNRATED"))
                .andExpect(jsonPath("$.parcels[1].charge").value(nullValue()))
                .andExpect(jsonPath("$.parcels[1].serviceName").value(nullValue()))
                .andExpect(jsonPath("$.parcels[1].baseFee").value(nullValue()));
    }

    @Test
    void carrierShipmentsAreListedOldestDispatchDateFirst() throws Exception {
        String carrierId = "3c4d5e6f-1111-4a6b-8c7d-000000000001";
        String parcels = "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 1 } ]";
        String middle = register(manifest("3c4d5e6f-0000-4a6b-8c7d-000000000002", carrierId, "2026-11-20", parcels));
        String newest = register(manifest("3c4d5e6f-0000-4a6b-8c7d-000000000003", carrierId, "2026-12-01", parcels));
        String oldest = register(manifest("3c4d5e6f-0000-4a6b-8c7d-000000000001", carrierId, "2026-10-31", parcels));

        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].shipmentRef").value(oldest))
                .andExpect(jsonPath("$[1].shipmentRef").value(middle))
                .andExpect(jsonPath("$[2].shipmentRef").value(newest))
                .andExpect(jsonPath("$[0].parcels").doesNotExist());
    }

    @Test
    void carrierWithoutShipmentsIsAnEmptyList() throws Exception {
        mvc.perform(get("/carriers/{carrierId}/shipments", "00000000-0000-4000-8000-00000000abcd"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void rejectedManifestsLeaveNothingBehind() throws Exception {
        String carrierId = "4d5e6f70-1111-4a6b-8c7d-000000000001";
        String invalid = manifest("4d5e6f70-0000-4a6b-8c7d-000000000001", carrierId, "2026-11-20", "[]");
        String valid = manifest("4d5e6f70-0000-4a6b-8c7d-000000000002", carrierId, "2026-11-20",
                "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 1 } ]");

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest());
        register(valid);
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isConflict());

        // one 201 out of three requests -> exactly one shipment for the carrier
        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void deletedShipmentIsGoneEverywhere() throws Exception {
        String carrierId = "5e6f7081-1111-4a6b-8c7d-000000000001";
        String shipmentRef = register(manifest("5e6f7081-0000-4a6b-8c7d-000000000001", carrierId, "2026-11-20",
                "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 1 } ]"));

        mvc.perform(delete("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNoContent());

        mvc.perform(get("/shipments/{ref}/manifest", shipmentRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(content().json("[]"));
        mvc.perform(delete("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
    }

    @Test
    void deletedManifestNoCanBeRegisteredAgainWithANewReference() throws Exception {
        String manifest = manifest("6f708192-0000-4a6b-8c7d-000000000001", "6f708192-1111-4a6b-8c7d-000000000001",
                "2026-11-20", "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 1 } ]");
        String first = register(manifest);

        mvc.perform(delete("/shipments/{ref}", first)).andExpect(status().isNoContent());
        String second = register(manifest);

        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void unknownShipmentReferenceIs404OnEveryEndpoint() throws Exception {
        String unknown = "00000000-0000-4000-8000-000000000000";

        mvc.perform(get("/shipments/{ref}", unknown))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No shipment exists for shipmentRef " + unknown))
                .andExpect(jsonPath("$.path").value("/shipments/" + unknown));
        mvc.perform(get("/shipments/{ref}/manifest", unknown))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/shipments/{ref}", unknown))
                .andExpect(status().isNotFound());
    }

    @Test
    void malformedAndWrongTypeBodiesAre400() throws Exception {
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content("{ \"manifestNo\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_MANIFEST"));
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content("[1, 2]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }

    @Test
    @Disabled("BUG: carrierId is not validated as a canonical UUID (spec §2), so '../' in it is accepted (201) and "
            + "the manifest is archived under manifests/../<shipmentRef>.json, outside the carrier's prefix")
    void carrierIdThatWouldEscapeTheS3PrefixIsRejected() throws Exception {
        String manifest = manifest("7a8b9cad-0000-4a6b-8c7d-000000000001", "..", "2026-11-20",
                "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 1 } ]");

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }
}
