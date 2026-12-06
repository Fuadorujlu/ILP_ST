package de.campusshop.dispatch.service;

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
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ShipmentQueryService} with mocked repository and archive.
 */
@ExtendWith(MockitoExtension.class)
class ShipmentQueryServiceTest {

    private static final String SHIPMENT_REF = "1f2e3d4c-5b6a-4789-8abc-def012345678";
    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final String MANIFEST_KEY = "manifests/" + CARRIER_ID + "/" + SHIPMENT_REF + ".json";

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;

    private ShipmentQueryService service;

    private final ShipmentItem item = new ShipmentItem(
            SHIPMENT_REF,
            "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
            CARRIER_ID,
            LocalDate.parse("2026-11-20"),
            Instant.parse("2026-11-20T09:15:00Z"),
            ShipmentState.REGISTERED,
            2,
            new BigDecimal("16.99"),
            MANIFEST_KEY
    );

    @BeforeEach
    void setUp() {
        service = new ShipmentQueryService(shipments, archive, new ManifestMapper());
    }

    @Test
    void deleteRemovesIndexThenArchive() {
        when(shipments.get(SHIPMENT_REF)).thenReturn(Optional.of(item));

        service.delete(SHIPMENT_REF);

        InOrder inOrder = inOrder(shipments, archive);
        inOrder.verify(shipments).remove(SHIPMENT_REF);
        inOrder.verify(archive).remove(MANIFEST_KEY);
    }

    @Test
    void deleteUnknownRemovesNothing() {
        when(shipments.get("unknown")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete("unknown"))
                .isInstanceOf(ShipmentNotFoundException.class);

        verify(shipments, never()).remove(any());
        verify(archive, never()).remove(any());
    }
}
