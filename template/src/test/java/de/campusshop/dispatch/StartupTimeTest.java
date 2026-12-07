package de.campusshop.dispatch;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the real application on a random port and checks it is healthy within 30 seconds.
 */
@Tag("performance")
class StartupTimeTest {

    @Test
    void healthIsUpWithinThirtySeconds() {
        long start = System.nanoTime();
        ConfigurableApplicationContext ctx = new SpringApplicationBuilder(DispatchApplication.class)
                .profiles("inmemory")
                .properties("tariff-service.mode=simulation", "server.port=0")
                .run();
        long startupMs = (System.nanoTime() - start) / 1_000_000;

        try {
            String port = ctx.getEnvironment().getProperty("local.server.port");
            Map<?, ?> health = RestClient.create().get()
                    .uri("http://localhost:" + port + "/actuator/health")
                    .retrieve()
                    .body(Map.class);

            System.out.println("Start-up time: " + startupMs + " ms");
            assertThat(health.get("status")).isEqualTo("UP");
            assertThat(startupMs).isLessThan(30_000);
        } finally {
            ctx.close();
        }
    }
}
