package de.campusshop.dispatch.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives a discount through the whole API with the {@code inmemory} profile and simulated tariffs.
 * The clock is mocked so the test can move to the end of the window.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class DiscountApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private Clock clock;

    private ResultActions register() throws Exception {
        String manifest = """
                { "manifestNo": "%s",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ] }
                """.formatted(UUID.randomUUID());
        return mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated());
    }

    @Test
    void applyRegisterInsideAndAfterTheWindow() throws Exception {
        String discount = """
                { "tariffCode": "TRF-1", "discountAmount": 1.50,
                  "validFrom": "2026-11-20T09:15:00Z", "validUntil": "2026-11-22T09:15:00Z" }
                """;
        when(clock.instant()).thenReturn(Instant.parse("2026-11-20T09:15:00Z"));

        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(discount))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalCharge").value(4.50));

        // (3.00 + 1.20 × 2.5) × 1.10 = 6.60
        when(clock.instant()).thenReturn(Instant.parse("2026-11-22T09:14:59Z"));
        register()
                .andExpect(jsonPath("$.parcels[0].baseFee").value(3.00))
                .andExpect(jsonPath("$.totalCharge").value(6.60));

        when(clock.instant()).thenReturn(Instant.parse("2026-11-22T09:15:00Z"));
        register()
                .andExpect(jsonPath("$.parcels[0].baseFee").value(4.50))
                .andExpect(jsonPath("$.totalCharge").value(8.25));
    }
}
