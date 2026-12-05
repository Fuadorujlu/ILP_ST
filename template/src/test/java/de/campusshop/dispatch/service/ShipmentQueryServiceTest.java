package de.campusshop.dispatch.service;

import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ShipmentQueryService} with a <b>mocked</b> repository and archive. Cover the
 * look-ups, the 404 paths and the documented deletion policy (index first, then the S3 object).
 */
@ExtendWith(MockitoExtension.class)
class ShipmentQueryServiceTest {

    private static final String SHIPMENT_REF = "1f2e3d4c-5b6a-4789-8abc-def012345678";
    private static final String UNKNOWN_REF = "00000000-0000-4000-8000-000000000000";
    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final byte[] RAW = "{\"carrierInternalNotes\":\"kept\"}".getBytes(StandardCharsets.UTF_8);

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;

    private ShipmentQueryService service;

    private final ShipmentItem item = shipment(SHIPMENT_REF, "2026-11-20");

    @BeforeEach
    void setUp() {
        service = new ShipmentQueryService(shipments, archive, new ManifestMapper());
    }

    private static ShipmentItem shipment(String shipmentRef, String dispatchDate) {
        ShipmentItem shipmentItem = new ShipmentItem(
                shipmentRef,
                "manifest-" + shipmentRef,
                CARRIER_ID,
                LocalDate.parse(dispatchDate),
                Instant.parse("2026-11-20T09:15:00Z"),
                ShipmentState.REGISTERED,
                2,
                new BigDecimal("16.99"),
                "manifests/" + CARRIER_ID + "/" + shipmentRef + ".json"
        );
        return shipmentItem;
    }

    @Test
    void findReturnsTheSummaryOfTheStoredItem() {
        when(shipments.get(SHIPMENT_REF)).thenReturn(Optional.of(item));

        ShipmentSummary summary = service.find(SHIPMENT_REF);

        assertThat(summary.shipmentRef()).isEqualTo(SHIPMENT_REF);
        assertThat(summary.manifestNo()).isEqualTo(item.manifestNo());
        assertThat(summary.carrierId()).isEqualTo(CARRIER_ID);
        assertThat(summary.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(summary.manifestKey()).isEqualTo(item.manifestKey());
    }

    @Test
    void findOfAnUnknownShipmentIsNotFound() {
        when(shipments.get(UNKNOWN_REF)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.find(UNKNOWN_REF))
                .isInstanceOf(ShipmentNotFoundException.class)
                .hasMessage("No shipment exists for shipmentRef " + UNKNOWN_REF);
    }

    @Test
    void listByCarrierKeepsTheRepositoryOrder() {
        ShipmentItem older = shipment("a-older", "2026-11-18");
        ShipmentItem newer = shipment("b-newer", "2026-11-20");
        when(shipments.listByCarrier(CARRIER_ID)).thenReturn(List.of(older, newer));

        List<ShipmentSummary> summaries = service.listByCarrier(CARRIER_ID);

        assertThat(summaries).extracting(ShipmentSummary::shipmentRef).containsExactly("a-older", "b-newer");
        assertThat(summaries).extracting(ShipmentSummary::dispatchDate)
                .containsExactly(LocalDate.parse("2026-11-18"), LocalDate.parse("2026-11-20"));
    }

    @Test
    void listByCarrierWithoutShipmentsIsEmptyNotAnError() {
        when(shipments.listByCarrier(CARRIER_ID)).thenReturn(List.of());

        assertThat(service.listByCarrier(CARRIER_ID)).isEmpty();
    }

    @Test
    void manifestReturnsTheArchivedBytesUnderTheItemsKey() {
        when(shipments.get(SHIPMENT_REF)).thenReturn(Optional.of(item));
        when(archive.fetch(item.manifestKey())).thenReturn(Optional.of(RAW));

        assertThat(service.manifest(SHIPMENT_REF)).isEqualTo(RAW);
    }

    @Test
    void manifestOfAnUnknownShipmentIsNotFoundAndS3IsNotRead() {
        when(shipments.get(UNKNOWN_REF)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.manifest(UNKNOWN_REF))
                .isInstanceOf(ShipmentNotFoundException.class);

        verifyNoInteractions(archive);
    }

    @Test
    void manifestMissingFromS3IsNotFound() {
        // the item points at an object that is gone: 404, not a 500 and not an empty body
        when(shipments.get(SHIPMENT_REF)).thenReturn(Optional.of(item));
        when(archive.fetch(item.manifestKey())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.manifest(SHIPMENT_REF))
                .isInstanceOf(ShipmentNotFoundException.class)
                .hasMessageContaining(SHIPMENT_REF);
    }

    @Test
    void deleteRemovesTheIndexItemFirstAndThenTheArchivedManifest() {
        when(shipments.get(SHIPMENT_REF)).thenReturn(Optional.of(item));

        service.delete(SHIPMENT_REF);

        InOrder order = inOrder(shipments, archive);
        order.verify(shipments).get(SHIPMENT_REF);
        order.verify(shipments).remove(SHIPMENT_REF);
        order.verify(archive).remove(item.manifestKey());
    }

    @Test
    void deleteOfAnUnknownShipmentIsNotFoundAndDeletesNothing() {
        when(shipments.get(UNKNOWN_REF)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(UNKNOWN_REF))
                .isInstanceOf(ShipmentNotFoundException.class);

        verify(shipments, never()).remove(anyString());
        verifyNoInteractions(archive);
    }

    @Test
    void failedIndexDeleteLeavesTheArchivedManifestAlone() {
        // deleting the index first means a failure here can never leave an item pointing at a missing manifest
        when(shipments.get(SHIPMENT_REF)).thenReturn(Optional.of(item));
        doThrow(new RuntimeException("DynamoDB unavailable")).when(shipments).remove(SHIPMENT_REF);

        assertThatThrownBy(() -> service.delete(SHIPMENT_REF))
                .hasMessage("DynamoDB unavailable");

        verify(archive, never()).remove(any());
    }
}
