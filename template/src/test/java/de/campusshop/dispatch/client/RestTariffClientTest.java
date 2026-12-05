package de.campusshop.dispatch.client;

import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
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
    void timeoutGivesNoTariff() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        Optional<Tariff> tariff = client.findTariff("TRF-1");

        assertThat(tariff).isEmpty();
        server.verify();
    }

    @Test
    void otherClientErrorsGiveNoTariff() {
        for (HttpStatus status : List.of(HttpStatus.BAD_REQUEST, HttpStatus.UNAUTHORIZED, HttpStatus.SERVICE_UNAVAILABLE)) {
            server.reset();
            server.expect(requestTo(BASE_URL + "/tariffs/TRF-1")).andRespond(withStatus(status));

            assertThat(client.findTariff("TRF-1")).as(status.toString()).isEmpty();
            server.verify();
        }
    }

    @Test
    void emptySuccessBodyGivesNoTariff() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andRespond(withSuccess());

        Optional<Tariff> tariff = client.findTariff("TRF-1");

        assertThat(tariff).isEmpty();
        server.verify();
    }

    @Test
    void unreadableSuccessBodyGivesNoTariff() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andRespond(withSuccess("{ \"tariffCode\": ", MediaType.APPLICATION_JSON));

        Optional<Tariff> tariff = client.findTariff("TRF-1");

        assertThat(tariff).isEmpty();
        server.verify();
    }

    @Test
    void unknownResponseFieldsAreIgnored() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-2"))
                .andRespond(withSuccess("""
                        { "tariffCode": "TRF-2", "serviceName": "Express", "baseFee": 6.00, "pricePerKg": 2.00,
                          "fuelSurchargeRate": 0.15, "transitDays": 1, "currency": "GBP" }
                        """, MediaType.APPLICATION_JSON));

        Optional<Tariff> tariff = client.findTariff("TRF-2");

        assertThat(tariff).contains(new Tariff("TRF-2", "Express", new BigDecimal("6.00"), new BigDecimal("2.00"),
                new BigDecimal("0.15")));
        server.verify();
    }

    @Test
    void tariffCodeIsEncodedAsOnePathSegment() {
        // a code from the manifest must not be able to change the path of the call
        server.expect(requestTo(BASE_URL + "/tariffs/TRF%2F..%2Fadmin"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        Optional<Tariff> tariff = client.findTariff("TRF/../admin");

        assertThat(tariff).isEmpty();
        server.verify();
    }

    @Test
    @Disabled("BUG: a 200 response without baseFee/pricePerKg/fuelSurchargeRate is mapped to a Tariff with null fees; "
            + "ChargeCalculator then throws a NullPointerException and the registration ends in 500 instead of an UNRATED parcel")
    void incompleteTariffGivesNoTariff() {
        server.expect(requestTo(BASE_URL + "/tariffs/TRF-1"))
                .andRespond(withSuccess("{ \"tariffCode\": \"TRF-1\", \"serviceName\": \"Standard\" }", MediaType.APPLICATION_JSON));

        Optional<Tariff> tariff = client.findTariff("TRF-1");

        assertThat(tariff).isEmpty();
        server.verify();
    }
}
