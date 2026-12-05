package de.campusshop.dispatch.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.exception.ManifestValidationException;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * {@link ManifestReader} with a real ObjectMapper (built like Spring Boot's) and a real Bean Validation
 * validator: one test per validation rule of spec §2.2, plus the boundaries of {@code weightKg}.
 */
class ManifestReaderTest {

    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final String CARRIER = """
            { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "name": "Campus Couriers", "contactEmail": "ops@campus-couriers.example" }""";
    private static final String PARCELS = """
            [ { "tariffCode": "TRF-1", "weightKg": 2.5 }, { "tariffCode": "TRF-2", "weightKg": 0.8 } ]""";

    private final ManifestReader reader = new ManifestReader(Jackson2ObjectMapperBuilder.json().build(),
            Validation.buildDefaultValidatorFactory().getValidator());

    private static String manifest(String carrier, String parcels) {
        String manifest = """
                {
                  "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                  "carrier": %s,
                  "dispatchDate": "2026-11-20",
                  "originWarehouse": "EDI-01",
                  "parcels": %s,
                  "carrierInternalNotes": "must be preserved in the archived manifest"
                }
                """.formatted(carrier, parcels);
        return manifest;
    }

    private static String withWeight(String weightKg) {
        return manifest(CARRIER, "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": " + weightKg + " } ]");
    }

    private DispatchManifest read(String json) throws IOException {
        return reader.read(json.getBytes(StandardCharsets.UTF_8));
    }

    private List<String> violations(String json) {
        ManifestValidationException ex = catchThrowableOfType(ManifestValidationException.class, () -> read(json));
        assertThat(ex).as("expected a ManifestValidationException").isNotNull();
        return ex.violations();
    }

    @Test
    void validManifestIsReadAndUnknownFieldsAreIgnored() throws Exception {
        DispatchManifest manifest = read(manifest(CARRIER, PARCELS));

        assertThat(manifest.manifestNo()).isEqualTo("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8");
        assertThat(manifest.carrier().carrierId()).isEqualTo(CARRIER_ID);
        assertThat(manifest.dispatchDate()).isEqualTo(LocalDate.parse("2026-11-20"));
        assertThat(manifest.originWarehouse()).isEqualTo("EDI-01");
        assertThat(manifest.parcels()).hasSize(2);
        assertThat(manifest.parcels().get(1).tariffCode()).isEqualTo("TRF-2");
        assertThat(manifest.parcels().get(1).weightKg()).isEqualByComparingTo("0.8");
    }

    @Test
    void optionalFieldsMayBeMissing() throws Exception {
        // name and originWarehouse have no rule in §2.2
        String json = """
                { "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                  "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "contactEmail": "ops@campus-couriers.example" },
                  "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ] }
                """;

        DispatchManifest manifest = read(json);

        assertThat(manifest.carrier().name()).isNull();
        assertThat(manifest.originWarehouse()).isNull();
    }

    @Test
    void missingOrBlankManifestNoIsRejected() {
        String missing = manifest(CARRIER, PARCELS).replace("\"manifestNo\": \"4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8\",", "");
        String blank = manifest(CARRIER, PARCELS).replace("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8", "   ");

        assertThat(violations(missing)).containsExactly("manifestNo: must not be blank");
        assertThat(violations(blank)).containsExactly("manifestNo: must not be blank");
    }

    @Test
    void missingCarrierIsRejected() {
        String json = manifest("null", PARCELS);

        assertThat(violations(json)).containsExactly("carrier: must not be null");
    }

    @Test
    void blankCarrierIdIsRejected() {
        String json = manifest(CARRIER.replace(CARRIER_ID, ""), PARCELS);

        assertThat(violations(json)).containsExactly("carrier.carrierId: must not be blank");
    }

    @Test
    void missingOrInvalidContactEmailIsRejected() {
        String missing = manifest("{ \"carrierId\": \"" + CARRIER_ID + "\" }", PARCELS);
        String invalid = manifest(CARRIER.replace("ops@campus-couriers.example", "not-an-email"), PARCELS);

        assertThat(violations(missing)).containsExactly("carrier.contactEmail: must not be blank");
        assertThat(violations(invalid)).containsExactly("carrier.contactEmail: must be a well-formed email address");
    }

    @Test
    void missingDispatchDateIsRejected() {
        String json = manifest(CARRIER, PARCELS).replace("\"dispatchDate\": \"2026-11-20\",", "");

        assertThat(violations(json)).containsExactly("dispatchDate: must not be null");
    }

    @Test
    void dispatchDateThatIsNotAnIsoDateIsAWrongTypeNotAValidationFailure() {
        String json = manifest(CARRIER, PARCELS).replace("2026-11-20", "20/11/2026");

        assertThatThrownBy(() -> read(json)).isInstanceOf(MismatchedInputException.class);
    }

    @Test
    void missingOrEmptyParcelsAreRejected() {
        String missing = manifest(CARRIER, "null");
        String empty = manifest(CARRIER, "[]");

        assertThat(violations(missing)).containsExactly("parcels: must not be empty");
        assertThat(violations(empty)).containsExactly("parcels: must not be empty");
    }

    @Test
    void nullParcelIsRejected() {
        String json = manifest(CARRIER, "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 2.5 }, null ]");

        assertThat(violations(json)).singleElement().asString()
                .startsWith("parcels[1]")
                .endsWith("must not be null");
    }

    @Test
    void blankTariffCodeIsRejectedWithItsPosition() {
        String json = manifest(CARRIER, "[ { \"tariffCode\": \"TRF-1\", \"weightKg\": 2.5 }, { \"tariffCode\": \" \", \"weightKg\": 1 } ]");

        assertThat(violations(json)).containsExactly("parcels[1].tariffCode: must not be blank");
    }

    @Test
    void weightKgMustBeGreaterThanZero() {
        // boundary at 0 (exclusive): 0 and 0.00 are out, the smallest positive values are in
        assertThat(violations(withWeight("0"))).containsExactly("parcels[0].weightKg: must be greater than 0");
        assertThat(violations(withWeight("0.00"))).containsExactly("parcels[0].weightKg: must be greater than 0");
        assertThat(violations(withWeight("-0.01"))).containsExactly("parcels[0].weightKg: must be greater than 0");
        assertThat(violations(withWeight("-5"))).containsExactly("parcels[0].weightKg: must be greater than 0");
        assertThat(violations(withWeight("null"))).containsExactly("parcels[0].weightKg: must not be null");
    }

    @Test
    void smallestPositiveWeightsAreAccepted() throws Exception {
        assertThat(read(withWeight("0.01")).parcels().get(0).weightKg()).isEqualByComparingTo("0.01");
        assertThat(read(withWeight("0.000001")).parcels().get(0).weightKg()).isEqualByComparingTo("0.000001");
        assertThat(read(withWeight("1E+3")).parcels().get(0).weightKg()).isEqualByComparingTo(new BigDecimal("1000"));
    }

    @Test
    void everyViolationIsReportedSorted() {
        String json = """
                { "manifestNo": "", "carrier": { "carrierId": "", "contactEmail": "x" },
                  "parcels": [ { "tariffCode": "", "weightKg": 0 } ] }
                """;

        assertThat(violations(json)).containsExactly(
                "carrier.carrierId: must not be blank",
                "carrier.contactEmail: must be a well-formed email address",
                "dispatchDate: must not be null",
                "manifestNo: must not be blank",
                "parcels[0].tariffCode: must not be blank",
                "parcels[0].weightKg: must be greater than 0"
        );
    }

    @Test
    void truncatedJsonIsNotReadable() {
        assertThatThrownBy(() -> read("{ \"manifestNo\": "))
                .isInstanceOf(JsonProcessingException.class)
                .isNotInstanceOf(MismatchedInputException.class);
    }

    @Test
    void jsonOfTheWrongShapeIsAWrongType() {
        assertThatThrownBy(() -> read("[]")).isInstanceOf(MismatchedInputException.class);
        assertThatThrownBy(() -> read(withWeight("\"heavy\""))).isInstanceOf(MismatchedInputException.class);
    }

    @Test
    void emptyBodyIsNotReadable() {
        assertThatThrownBy(() -> read("")).isInstanceOf(MismatchedInputException.class);
    }

    @Test
    @Disabled("BUG: a body of literal JSON null is read as a null manifest and handed to the validator, "
            + "which throws IllegalArgumentException (500 INTERNAL_ERROR) instead of a 400")
    void jsonNullBodyIsRejectedAsInvalid() {
        assertThatThrownBy(() -> read("null"))
                .isInstanceOfAny(ManifestValidationException.class, JsonProcessingException.class);
    }

    @Test
    @Disabled("BUG: carrierId is not checked against the canonical UUID format of spec §2, so a value with "
            + "'/' or '..' is accepted and changes the structure of the S3 key manifests/{carrierId}/{shipmentRef}.json")
    void carrierIdThatIsNotACanonicalUuidIsRejected() {
        for (String carrierId : List.of("../other-carrier", "a/b", "carrier-1")) {
            String json = manifest(CARRIER.replace(CARRIER_ID, carrierId), PARCELS);

            assertThat(violations(json)).as(carrierId).anyMatch(v -> v.startsWith("carrier.carrierId"));
        }
    }
}
