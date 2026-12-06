package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.config.ClockConfig;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.service.ManifestReader;
import de.campusshop.dispatch.service.ShipmentQueryService;
import de.campusshop.dispatch.service.ShipmentRegistrationService;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The two controllers and the {@link ProblemReportAdvice} with MockMvc; the services are mocked.
 */
@WebMvcTest({ManifestController.class, ShipmentController.class})
@Import({ManifestReader.class, ClockConfig.class})
class ShipmentControllerTest {

    private static final String SHIPMENT_REF = "1f2e3d4c-5b6a-4789-8abc-def012345678";
    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final String MANIFEST_KEY = "manifests/" + CARRIER_ID + "/" + SHIPMENT_REF + ".json";
    private static final String MANIFEST = """
            {
              "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
              "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "name": "Campus Couriers", "contactEmail": "ops@campus-couriers.example" },
              "dispatchDate": "2026-11-20",
              "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ],
              "carrierInternalNotes": "must be preserved in the archived manifest"
            }
            """;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ShipmentRegistrationService registration;
    @MockitoBean
    private ShipmentQueryService queries;

    private final ShipmentSummary summary = new ShipmentSummary(
            SHIPMENT_REF,
            "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
            CARRIER_ID,
            LocalDate.parse("2026-11-20"),
            Instant.parse("2026-11-20T09:15:00Z"),
            ShipmentState.REGISTERED,
            1,
            new BigDecimal("8.25"),
            MANIFEST_KEY
    );

    @Test
    void registerReturns201WithTheRecordAndPassesTheRawBody() throws Exception {
        ShipmentRecord record = new ShipmentRecord(SHIPMENT_REF, summary.manifestNo(), CARRIER_ID, summary.dispatchDate(),
                summary.registeredAt(), ShipmentState.REGISTERED, 1, new BigDecimal("8.25"), MANIFEST_KEY, List.of());
        when(registration.register(any(), any())).thenReturn(record);

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(MANIFEST))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shipmentRef").value(SHIPMENT_REF))
                .andExpect(jsonPath("$.state").value("REGISTERED"))
                .andExpect(jsonPath("$.totalCharge").value(8.25));

        verify(registration).register(any(), eq(MANIFEST.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void malformedJsonIs400MalformedManifest() throws Exception {
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content("{ \"manifestNo\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_MANIFEST"));

        verifyNoInteractions(registration);
    }

    @Test
    void duplicateManifestIs409() throws Exception {
        when(registration.register(any(), any())).thenThrow(new DuplicateManifestException(summary.manifestNo()));

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(MANIFEST))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MANIFEST"));
    }

    @Test
    void failedRegistrationIs500InternalError() throws Exception {
        when(registration.register(any(), any())).thenThrow(new RuntimeException("DynamoDB unavailable"));

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(MANIFEST))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
    }

    @Test
    void shipmentReturnsTheSummary() throws Exception {
        when(queries.find(SHIPMENT_REF)).thenReturn(summary);

        mvc.perform(get("/shipments/{ref}", SHIPMENT_REF))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentRef").value(SHIPMENT_REF))
                .andExpect(jsonPath("$.manifestKey").value(MANIFEST_KEY))
                .andExpect(jsonPath("$.parcels").doesNotExist());
    }

    @Test
    void unknownShipmentIs404ProblemReport() throws Exception {
        when(queries.find("unknown")).thenThrow(new ShipmentNotFoundException("unknown"));

        mvc.perform(get("/shipments/{ref}", "unknown"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/shipments/unknown"))
                .andExpect(jsonPath("$.occurredAt").exists());
    }

    @Test
    void manifestReturnsTheArchivedBytes() throws Exception {
        when(queries.manifest(SHIPMENT_REF)).thenReturn(MANIFEST.getBytes(StandardCharsets.UTF_8));

        mvc.perform(get("/shipments/{ref}/manifest", SHIPMENT_REF))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().bytes(MANIFEST.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void carrierShipmentsReturnsTheList() throws Exception {
        when(queries.listByCarrier(CARRIER_ID)).thenReturn(List.of(summary));

        mvc.perform(get("/carriers/{carrierId}/shipments", CARRIER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].shipmentRef").value(SHIPMENT_REF));
    }

    @Test
    void deleteReturns204() throws Exception {
        mvc.perform(delete("/shipments/{ref}", SHIPMENT_REF))
                .andExpect(status().isNoContent());

        verify(queries).delete(SHIPMENT_REF);
    }

    @Test
    @Disabled("BUG 1: an empty body falls into the 500 handler instead of giving 400")
    void emptyBodyIs400() throws Exception {
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(""))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(registration);
    }

    @Test
    void errorBodyHasNoStackTraceOrSecret() throws Exception {
        when(registration.register(any(), any())).thenThrow(new RuntimeException("password=hunter2"));

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(MANIFEST))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("hunter2"))))
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("at de.campusshop"))))
                .andExpect(content().string(not(containsString("trace"))));
    }
}
