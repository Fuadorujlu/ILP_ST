package de.campusshop.dispatch.controller;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.endsWith;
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

    @Test
    void malformedJsonIs400MalformedManifest() throws Exception {
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content("{ \"manifestNo\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_MANIFEST"));
    }

    @Test
    void unknownShipmentManifestIs404() throws Exception {
        mvc.perform(get("/shipments/{ref}/manifest", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.path").value(endsWith("/manifest")));
    }

    @Test
    void unknownTariffStillRegisters() throws Exception {
        String manifest = """
                { "manifestNo": "%s",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-999", "weightKg": 2.5 } ] }
                """.formatted(UUID.randomUUID());

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parcels[0].rating").value("UNRATED"))
                .andExpect(jsonPath("$.parcels[0].charge").value(nullValue()))
                .andExpect(jsonPath("$.totalCharge").value(0.00));
    }

    @Test
    void serviceKeepsWorkingAfterFailures() throws Exception {
        String manifest = """
                { "manifestNo": "%s",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ] }
                """.formatted(UUID.randomUUID());

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content("{ \"manifestNo\": "));
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(""));

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated());
    }
}
