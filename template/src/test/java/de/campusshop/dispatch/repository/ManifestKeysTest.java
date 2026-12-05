package de.campusshop.dispatch.repository;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ManifestKeysTest {

    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final String SHIPMENT_REF = "1f2e3d4c-5b6a-4789-8abc-def012345678";

    @Test
    void keyFollowsTheSpecLayout() {
        assertThat(ManifestKeys.keyFor(CARRIER_ID, SHIPMENT_REF))
                .isEqualTo("manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json");
    }

    @Test
    void canonicalUuidsGiveExactlyThreeSegments() {
        String[] segments = ManifestKeys.keyFor(CARRIER_ID, SHIPMENT_REF).split("/");

        assertThat(segments).containsExactly("manifests", CARRIER_ID, SHIPMENT_REF + ".json");
    }

    @Test
    void keyIsBuiltVerbatimSoTheCallerMustValidateTheIds() {
        // documents why carrierId needs the UUID check: the key builder does not escape anything
        assertThat(ManifestKeys.keyFor("../other", SHIPMENT_REF)).isEqualTo("manifests/../other/" + SHIPMENT_REF + ".json");
        assertThat(ManifestKeys.keyFor("a/b", SHIPMENT_REF).split("/")).hasSize(4);
    }
}
