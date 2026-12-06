package de.campusshop.dispatch.controller;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Times registrations of 10-parcel manifests in-process. MockMvc skips the network, so this only
 * bounds the service's own code.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
@Tag("performance")
class RegistrationPerformanceTest {

    private static final int WARM_UP = 20;
    private static final int RUNS = 200;
    private static final int RESAMPLES = 1000;

    @Autowired
    private MockMvc mvc;

    private String manifest() {
        String parcels = IntStream.rangeClosed(1, 10)
                .mapToObj(i -> "{ \"tariffCode\": \"TRF-" + i + "\", \"weightKg\": 1.5 }")
                .collect(Collectors.joining(", "));
        return """
                { "manifestNo": "%s",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [ %s ] }
                """.formatted(UUID.randomUUID(), parcels);
    }

    private long register() throws Exception {
        String manifest = manifest();
        long start = System.nanoTime();
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated());
        return System.nanoTime() - start;
    }

    private static double p95(long[] times) {
        long[] sorted = times.clone();
        Arrays.sort(sorted);
        return sorted[(int) Math.ceil(0.95 * sorted.length) - 1] / 1_000_000.0;
    }

    @Test
    void p95RegistrationTimeIsWithinBudget() throws Exception {
        for (int i = 0; i < WARM_UP; i++) {
            register();
        }
        long[] times = new long[RUNS];
        for (int i = 0; i < RUNS; i++) {
            times[i] = register();
        }

        double mean = LongStream.of(times).average().orElseThrow() / 1_000_000.0;
        double p95 = p95(times);

        Random random = new Random(42);
        double[] bootstrapP95s = new double[RESAMPLES];
        for (int r = 0; r < RESAMPLES; r++) {
            long[] resample = new long[RUNS];
            for (int i = 0; i < RUNS; i++) {
                resample[i] = times[random.nextInt(RUNS)];
            }
            bootstrapP95s[r] = p95(resample);
        }
        Arrays.sort(bootstrapP95s);
        double lower = bootstrapP95s[(int) (0.025 * RESAMPLES)];
        double upper = bootstrapP95s[(int) (0.975 * RESAMPLES) - 1];

        System.out.printf("mean %.2f ms, p95 %.2f ms, 95%% CI for p95 [%.2f, %.2f] ms%n", mean, p95, lower, upper);
        Files.writeString(Path.of("target", "registration-times.csv"), LongStream.of(times)
                .mapToObj(t -> String.valueOf(t / 1_000_000.0))
                .collect(Collectors.joining("\n", "ms\n", "\n")));

        assertThat(p95).isLessThan(200.0);
    }
}
