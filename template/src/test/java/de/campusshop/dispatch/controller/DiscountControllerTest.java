package de.campusshop.dispatch.controller;

import com.fasterxml.jackson.databind.json.JsonMapper;
import de.campusshop.dispatch.client.SimulationTariffClient;
import de.campusshop.dispatch.config.ClockConfig;
import de.campusshop.dispatch.exception.ActiveDiscountException;
import de.campusshop.dispatch.exception.TariffNotFoundException;
import de.campusshop.dispatch.model.Discount;
import de.campusshop.dispatch.repository.InMemoryDiscountRepository;
import de.campusshop.dispatch.service.DiscountReader;
import de.campusshop.dispatch.service.DiscountService;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The {@link DiscountController} and the {@link ProblemReportAdvice} with MockMvc; the service is mocked.
 */
@WebMvcTest(DiscountController.class)
@Import({DiscountReader.class, ClockConfig.class})
@ActiveProfiles("inmemory")
class DiscountControllerTest {

    private static final String DISCOUNT = """
            { "tariffCode": "TRF-1", "discountAmount": 1.50,
              "validFrom": "2026-11-20T09:15:00Z", "validUntil": "2026-11-22T09:15:00Z" }
            """;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DiscountService discounts;

    @Test
    void applyReturns201WithTheDiscount() throws Exception {
        when(discounts.apply(any())).thenReturn(new Discount("TRF-1", new BigDecimal("4.50"), new BigDecimal("1.50"),
                Instant.parse("2026-11-20T09:15:00Z"), Instant.parse("2026-11-22T09:15:00Z")));

        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(DISCOUNT))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tariffCode").value("TRF-1"))
                .andExpect(jsonPath("$.originalCharge").value(4.50))
                .andExpect(jsonPath("$.discountAmount").value(1.50))
                .andExpect(jsonPath("$.validFrom").value("2026-11-20T09:15:00Z"))
                .andExpect(jsonPath("$.validUntil").value("2026-11-22T09:15:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{ \"tariffCode\": ", "[]"})
    void unreadableBodyIs400(String body) throws Exception {
        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.violations[0]").value(startsWith("body: ")));

        verifyNoInteractions(discounts);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "TRF-", "trf-1", "TRF-1a", "../TRF-1", "TRF-1/..", "TRF-1234567890"})
    void invalidTariffCodeIs400(String tariffCode) throws Exception {
        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(DISCOUNT.replace("TRF-1", tariffCode)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.violations[0]").value(startsWith("tariffCode: ")));

        verifyNoInteractions(discounts);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"cheap\"", "1e1000000000", "1e-1000000000"})
    void invalidDiscountAmountIs400(String discountAmount) throws Exception {
        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(DISCOUNT.replace("1.50", discountAmount)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        verifyNoInteractions(discounts);
    }

    @Test
    void missingValidUntilIs400() throws Exception {
        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON)
                        .content(DISCOUNT.replace("\"2026-11-22T09:15:00Z\"", "null")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations[0]").value("validUntil: must not be null"));

        verifyNoInteractions(discounts);
    }

    @Test
    void unknownTariffIs404() throws Exception {
        when(discounts.apply(any())).thenThrow(new TariffNotFoundException("TRF-1"));

        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(DISCOUNT))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("TARIFF_NOT_FOUND"));
    }

    @Test
    void activeDiscountIs409() throws Exception {
        when(discounts.apply(any())).thenThrow(new ActiveDiscountException("TRF-1"));

        mvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(DISCOUNT))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ACTIVE_DISCOUNT"));
    }

    @Test
    void deleteIs405() throws Exception {
        mvc.perform(delete("/discounts"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.errorCode").value("REQUEST_REJECTED"));

        verifyNoInteractions(discounts);
    }

    @Test
    void concurrentDiscountsGiveOne201AndOne409() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:15:00Z"), ZoneOffset.UTC);
        DiscountReader reader = new DiscountReader(JsonMapper.builder().findAndAddModules().build(),
                Validation.buildDefaultValidatorFactory().getValidator());
        // the check asks the ended discount, so both requests meet there before either one saves
        CyclicBarrier barrier = new CyclicBarrier(2);
        Discount ended = spy(new Discount("TRF-1", new BigDecimal("4.50"), new BigDecimal("1.50"),
                Instant.parse("2026-11-10T09:15:00Z"), Instant.parse("2026-11-12T09:15:00Z")));
        doAnswer(invocation -> {
            try {
                barrier.await(2, TimeUnit.SECONDS);
            } catch (BrokenBarrierException | TimeoutException e) {
                // the save is atomic, so the other request is still waiting; carry on alone
            }
            return invocation.callRealMethod();
        }).when(ended).hasEndedAt(any());
        InMemoryDiscountRepository repository = new InMemoryDiscountRepository();
        repository.saveIfNoneActive(ended, clock.instant());
        DiscountService racingService = new DiscountService(repository, new SimulationTariffClient(), clock);
        MockMvc racingMvc = MockMvcBuilders.standaloneSetup(new DiscountController(reader, racingService))
                .setControllerAdvice(new ProblemReportAdvice(clock))
                .build();
        Callable<Integer> apply = () -> racingMvc.perform(post("/discounts").contentType(MediaType.APPLICATION_JSON).content(DISCOUNT))
                .andReturn().getResponse().getStatus();
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Integer> first = executor.submit(apply);
            Future<Integer> second = executor.submit(apply);

            assertThat(List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
            verify(ended, atLeastOnce()).hasEndedAt(any());
        } finally {
            executor.shutdownNow();
        }
    }
}
