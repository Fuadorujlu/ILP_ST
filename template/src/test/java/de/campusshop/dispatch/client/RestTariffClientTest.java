package de.campusshop.dispatch.client;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import de.campusshop.dispatch.config.TariffClientConfig;
import de.campusshop.dispatch.config.TariffServiceProperties;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * {@link RestTariffClient} against a mocked HTTP server; the real tariff service is never called.
 */
class RestTariffClientTest {

    private static final String BASE_URL = "http://tariff-service:8082";

    private MockRestServiceServer server;
    private RestTariffClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestTariffClient(builder.build(), new ManifestMapper());
    }

    @Test
    void knownCodeIsMappedToATariff() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        { "tariffCode": "TRF-1", "serviceName": "Standard", "baseFee": 4.50, "pricePerKg": 1.20,
                          "fuelSurchargeRate": 0.10, "transitDays": 2 }
                        """, MediaType.APPLICATION_JSON));

        Optional<Tariff> tariff = client.findTariff("TRF-1");

        assertThat(tariff).isPresent();
        assertThat(tariff.get().code()).isEqualTo("TRF-1");
        assertThat(tariff.get().serviceName()).isEqualTo("Standard");
        assertThat(tariff.get().baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.get().pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.get().fuelSurchargeRate()).isEqualByComparingTo("0.10");
        server.verify();
    }

    @Test
    void unknownCodeGivesNoTariff() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-350"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        Optional<Tariff> tariff = client.findTariff("TRF-350");

        assertThat(tariff).isEmpty();
        server.verify();
    }

    @Test
    void serverErrorGivesNoTariff() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andRespond(withServerError());

        Optional<Tariff> tariff = client.findTariff("TRF-1");

        assertThat(tariff).isEmpty();
        server.verify();
    }

    @Test
    void serverErrorIsLoggedAsHttp500() {
        Logger clientLogger = (Logger) LoggerFactory.getLogger(RestTariffClient.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        clientLogger.addAppender(logs);
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andRespond(withServerError());

        try {
            Optional<Tariff> tariff = client.findTariff("TRF-1");

            assertThat(tariff).isEmpty();
            assertThat(logs.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anySatisfy(message -> assertThat(message).contains("TRF-1", "HTTP_500"));
            server.verify();
        } finally {
            clientLogger.detachAppender(logs);
        }
    }

    @Test
    void notFoundIsLoggedAsNotFound() {
        Logger clientLogger = (Logger) LoggerFactory.getLogger(RestTariffClient.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        clientLogger.addAppender(logs);
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-350"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        try {
            Optional<Tariff> tariff = client.findTariff("TRF-350");

            assertThat(tariff).isEmpty();
            assertThat(logs.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anySatisfy(message -> assertThat(message).contains("TRF-350 NOT_FOUND"));
            server.verify();
        } finally {
            clientLogger.detachAppender(logs);
        }
    }

    @Test
    void invalidJsonIsLoggedAsBadResponse() {
        Logger clientLogger = (Logger) LoggerFactory.getLogger(RestTariffClient.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        clientLogger.addAppender(logs);
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andRespond(withSuccess("{ \"tariffCode\": ", MediaType.APPLICATION_JSON));

        try {
            Optional<Tariff> tariff = client.findTariff("TRF-1");

            assertThat(tariff).isEmpty();
            assertThat(logs.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anySatisfy(message -> assertThat(message).contains("TRF-1", "BAD_RESPONSE"));
            server.verify();
        } finally {
            clientLogger.detachAppender(logs);
        }
    }

    @Test
    void slowTariffServiceIsCutOffWithinTheLimit() throws Exception {
        withSlowTariffService(slowClient -> {
            long start = System.nanoTime();
            Optional<Tariff> tariff = slowClient.findTariff("TRF-1");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(tariff).isEmpty();
            assertThat(elapsedMs).isBetween(1900L, 3000L);
        });
    }

    @Test
    void timeoutIsLoggedAsTimeoutOrIo() throws Exception {
        Logger clientLogger = (Logger) LoggerFactory.getLogger(RestTariffClient.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        clientLogger.addAppender(logs);

        try {
            withSlowTariffService(slowClient -> {
                Optional<Tariff> tariff = slowClient.findTariff("TRF-1");

                assertThat(tariff).isEmpty();
                assertThat(logs.list)
                        .filteredOn(event -> event.getLevel() == Level.WARN)
                        .extracting(ILoggingEvent::getFormattedMessage)
                        .anySatisfy(message -> assertThat(message).contains("TRF-1", "TIMEOUT_OR_IO"));
            });
        } finally {
            clientLogger.detachAppender(logs);
        }
    }

    private void withSlowTariffService(Consumer<RestTariffClient> test) throws Exception {
        HttpServer slowServer = HttpServer.create(new InetSocketAddress(0), 0);
        ExecutorService handlers = Executors.newCachedThreadPool();
        slowServer.createContext("/tariffs", exchange -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        slowServer.setExecutor(handlers);
        slowServer.start();

        try {
            String url = "http://localhost:" + slowServer.getAddress().getPort();
            new ApplicationContextRunner()
                    .withUserConfiguration(TariffClientConfig.class)
                    .withBean(RestClient.Builder.class, RestClient::builder)
                    .withBean(TariffServiceProperties.class, () -> new TariffServiceProperties("rest", url, 2000))
                    .run(context -> test.accept(new RestTariffClient(context.getBean(RestClient.class), new ManifestMapper())));
        } finally {
            slowServer.stop(0);
            handlers.shutdownNow();
        }
    }
}
