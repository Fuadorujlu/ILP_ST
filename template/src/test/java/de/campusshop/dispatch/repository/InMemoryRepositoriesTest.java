package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The in-memory stand-ins used by {@code ShipmentApiIntegrationTest}. The API tests only mean something if
 * these behave like S3 and DynamoDB where the API relies on it: carrier order, the duplicate check,
 * removing a missing key and stored bytes that cannot be changed from outside.
 */
class InMemoryRepositoriesTest {

    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final String KEY = "manifests/" + CARRIER_ID + "/1f2e3d4c-5b6a-4789-8abc-def012345678.json";

    private final InMemoryShipmentRepository shipments = new InMemoryShipmentRepository();
    private final InMemoryManifestArchive archive = new InMemoryManifestArchive();

    private static ShipmentItem shipment(String shipmentRef, String carrierId, String dispatchDate) {
        ShipmentItem shipmentItem = new ShipmentItem(
                shipmentRef,
                "manifest-" + shipmentRef,
                carrierId,
                LocalDate.parse(dispatchDate),
                Instant.parse("2026-11-20T09:15:00Z"),
                ShipmentState.REGISTERED,
                1,
                new BigDecimal("8.25"),
                "manifests/" + carrierId + "/" + shipmentRef + ".json"
        );
        return shipmentItem;
    }

    @Test
    void carrierListingIsOldestFirstAndOnlyThatCarrier() {
        shipments.put(shipment("c-newest", CARRIER_ID, "2026-11-22"));
        shipments.put(shipment("a-oldest", CARRIER_ID, "2026-11-18"));
        shipments.put(shipment("x-other", "00000000-0000-4000-8000-000000000001", "2026-11-01"));
        shipments.put(shipment("b-middle", CARRIER_ID, "2026-11-20"));

        assertThat(shipments.listByCarrier(CARRIER_ID)).extracting(ShipmentItem::shipmentRef)
                .containsExactly("a-oldest", "b-middle", "c-newest");
    }

    @Test
    void manifestExistsOnlyForAStoredManifestNo() {
        shipments.put(shipment("a", CARRIER_ID, "2026-11-20"));

        assertThat(shipments.manifestExists("manifest-a")).isTrue();
        assertThat(shipments.manifestExists("manifest-b")).isFalse();

        shipments.remove("a");

        assertThat(shipments.manifestExists("manifest-a")).isFalse();
        assertThat(shipments.get("a")).isEmpty();
    }

    @Test
    void archivedBytesCannotBeChangedFromOutside() {
        byte[] raw = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);

        archive.archive(KEY, raw);
        raw[0] = 'X';
        archive.fetch(KEY).orElseThrow()[1] = 'Y';

        assertThat(archive.fetch(KEY)).contains("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void removingAMissingKeyIsNotAnError() {
        archive.remove(KEY);

        assertThat(archive.fetch(KEY)).isEmpty();
    }
}
