package de.campusshop.dispatch.config;

import com.sun.net.httpserver.HttpServer;
import de.campusshop.dispatch.client.RestTariffClient;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link TariffClientConfig} with {@link RestTariffClient} over real HTTP against a local stub server (JDK
 * {@code HttpServer}), so the base URL and the timeout from configuration are what is actually used.
 */
class TariffClientConfigTest {

    private static final String TARIFF = """
            { "tariffCode": "TRF-1", "serviceName": "Standard", "baseFee": 4.50, "pricePerKg": 1.20,
              "fuelSurchargeRate": 0.10, "transitDays": 2 }
            """;

    private HttpServer server;
    private volatile long delayMs;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/tariffs/TRF-1", exchange -> {
            sleep(delayMs);
            byte[] body = TARIFF.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private RestTariffClient client(String url, int timeoutMs) {
        RestClient restClient = new TariffClientConfig().tariffRestClient(RestClient.builder(),
                new TariffServiceProperties("rest", url, timeoutMs));
        return new RestTariffClient(restClient, new ManifestMapper());
    }

    private String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Test
    void callsTheConfiguredBaseUrl() {
        Optional<Tariff> tariff = client(url(), 2000).findTariff("TRF-1");

        assertThat(tariff).isPresent();
        assertThat(tariff.get().baseFee()).isEqualByComparingTo("4.50");
    }

    @Test
    void slowTariffServiceEndsAsNoTariffAfterTheConfiguredTimeout() {
        delayMs = 3000;

        long start = System.nanoTime();
        Optional<Tariff> tariff = client(url(), 300).findTariff("TRF-1");
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(tariff).isEmpty();
        assertThat(took).isLessThan(Duration.ofMillis(2500));
    }

    @Test
    void unreachableTariffServiceIsNoTariff() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        assertThat(client("http://localhost:" + closedPort, 300).findTariff("TRF-1")).isEmpty();
    }
}
