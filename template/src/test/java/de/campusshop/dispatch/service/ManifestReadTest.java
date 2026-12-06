package de.campusshop.dispatch.service;

import com.fasterxml.jackson.databind.json.JsonMapper;
import de.campusshop.dispatch.exception.ManifestValidationException;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ManifestReader} without Spring. Each test changes one field of an otherwise valid manifest.
 */
public class ManifestReadTest {

    private static final String MANIFEST = """
            {
              "manifestNo": "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
              "carrier": { "carrierId": "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "name": "Campus Couriers", "contactEmail": "ops@campus-couriers.example" },
              "dispatchDate": "2026-11-20",
              "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ]
            }
            """;

    private final ManifestReader reader = new ManifestReader(JsonMapper.builder().findAndAddModules().build(),
            Validation.buildDefaultValidatorFactory().getValidator());

    private byte[] manifestWith(String field, String replacement) {
        return MANIFEST.replace(field, replacement).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void blankManifestNoIsRejected() {
        byte[] manifest = manifestWith("\"manifestNo\": \"4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8\"", "\"manifestNo\": \"  \"");

        assertThatThrownBy(() -> reader.read(manifest))
                .isInstanceOfSatisfying(ManifestValidationException.class,
                        e -> assertThat(e.violations()).containsExactly("manifestNo: must not be blank"));
    }

    @Test
    void emptyParcelListIsRejected() {
        byte[] manifest = manifestWith("\"parcels\": [ { \"tariffCode\": \"TRF-1\", \"weightKg\": 2.5 } ]", "\"parcels\": []");

        assertThatThrownBy(() -> reader.read(manifest))
                .isInstanceOfSatisfying(ManifestValidationException.class,
                        e -> assertThat(e.violations()).containsExactly("parcels: must not be empty"));
    }

    @Test
    void missingWeightIsRejected() {
        byte[] manifest = manifestWith("\"weightKg\": 2.5", "\"weightKg\": null");

        assertThatThrownBy(() -> reader.read(manifest))
                .isInstanceOfSatisfying(ManifestValidationException.class,
                        e -> assertThat(e.violations()).containsExactly("parcels[0].weightKg: must not be null"));
    }

    @ParameterizedTest
    @CsvSource({"-0.01, false", "0, false", "0.001, true", "0.01, true"})
    void weightBoundaries(String weightKg, boolean accepted) throws Exception {
        byte[] manifest = manifestWith("\"weightKg\": 2.5", "\"weightKg\": " + weightKg);

        if (accepted) {
            assertThat(reader.read(manifest).parcels().get(0).weightKg()).isEqualByComparingTo(weightKg);
        } else {
            assertThatThrownBy(() -> reader.read(manifest))
                    .isInstanceOfSatisfying(ManifestValidationException.class,
                            e -> assertThat(e.violations()).containsExactly("parcels[0].weightKg: must be greater than 0"));
        }
    }

    @Test
    @Disabled("BUG 4: a carrierId of .. is accepted and the S3 key becomes manifests/../{ref}.json")
    void pathTraversalCarrierIdIsRejected() {
        byte[] manifest = manifestWith("\"carrierId\": \"9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b\"", "\"carrierId\": \"..\"");

        assertThatThrownBy(() -> reader.read(manifest))
                .isInstanceOf(ManifestValidationException.class);
    }
}
