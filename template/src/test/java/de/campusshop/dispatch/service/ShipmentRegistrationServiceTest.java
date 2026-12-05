package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ShipmentRegistrationService} with <b>mocked</b> repository, archive and
 * tariff client. Cover the success path, the UNRATED path, the duplicate path and the clean-up when
 * the DynamoDB write fails. The mocks are wired for you below.
 */
@ExtendWith(MockitoExtension.class)
class ShipmentRegistrationServiceTest {

    private static final String MANIFEST_NO = "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8";
    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final byte[] RAW = "{\"carrierInternalNotes\":\"kept\"}".getBytes(StandardCharsets.UTF_8);

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;
    @Mock
    private TariffClient tariffClient;

    private ShipmentRegistrationService service;

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:15:00Z"), ZoneOffset.UTC);

    private final Tariff standard = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"));
    private final Tariff express = new Tariff("TRF-2", "Express", new BigDecimal("6.00"), new BigDecimal("2.00"), new BigDecimal("0.15"));

    @BeforeEach
    void setUp() {
        service = new ShipmentRegistrationService(shipments, archive, tariffClient, new ChargeCalculator(),
                new ManifestMapper(), clock);
    }

    private DispatchManifest manifest(String secondTariffCode, String secondWeightKg) {
        DispatchManifest manifest = new DispatchManifest(
                MANIFEST_NO,
                new CarrierDto(CARRIER_ID, "Campus Couriers", "ops@campus-couriers.example"),
                LocalDate.parse("2026-11-20"),
                "EDI-01",
                List.of(
                        new ParcelDto("TRF-1", new BigDecimal("2.5")),
                        new ParcelDto(secondTariffCode, new BigDecimal(secondWeightKg))
                )
        );
        return manifest;
    }

    @Test
    void registersArchivesAndIndexesAShipment() {
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(standard));
        when(tariffClient.findTariff("TRF-2")).thenReturn(Optional.of(express));

        ShipmentRecord record = service.register(manifest("TRF-2", "0.8"), RAW);

        assertThat(record.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(record.registeredAt()).isEqualTo(clock.instant());
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.parcels().get(0).charge()).isEqualByComparingTo("8.25");
        assertThat(record.parcels().get(1).charge()).isEqualByComparingTo("8.74");
        assertThat(record.parcels().get(0).rating()).isEqualTo(Rating.RATED);
        assertThat(record.parcels().get(1).rating()).isEqualTo(Rating.RATED);
        assertThat(record.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(record.manifestKey()).isEqualTo("manifests/" + CARRIER_ID + "/" + record.shipmentRef() + ".json");

        verify(archive).archive(record.manifestKey(), RAW);
        ArgumentCaptor<ShipmentItem> item = ArgumentCaptor.forClass(ShipmentItem.class);
        verify(shipments).put(item.capture());
        assertThat(item.getValue().shipmentRef()).isEqualTo(record.shipmentRef());
        assertThat(item.getValue().totalCharge()).isEqualByComparingTo("16.99");
        assertThat(item.getValue().manifestKey()).isEqualTo(record.manifestKey());
    }

    @Test
    void unknownTariffLeavesTheParcelUnrated() {
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(standard));
        when(tariffClient.findTariff("TRF-350")).thenReturn(Optional.empty());

        ShipmentRecord record = service.register(manifest("TRF-350", "1.0"), RAW);

        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.parcels()).hasSize(2);
        assertThat(record.parcels().get(1).parcelNo()).isEqualTo(2);
        assertThat(record.parcels().get(1).tariffCode()).isEqualTo("TRF-350");
        assertThat(record.parcels().get(1).rating()).isEqualTo(Rating.UNRATED);
        assertThat(record.parcels().get(1).serviceName()).isNull();
        assertThat(record.parcels().get(1).charge()).isNull();
        assertThat(record.totalCharge()).isEqualByComparingTo("8.25");
        verify(shipments).put(any(ShipmentItem.class));
    }

    @Test
    void duplicateManifestIsRejectedBeforeAnythingIsWritten() {
        when(shipments.manifestExists(MANIFEST_NO)).thenReturn(true);

        assertThatThrownBy(() -> service.register(manifest("TRF-2", "0.8"), RAW))
                .isInstanceOf(DuplicateManifestException.class);

        verifyNoInteractions(archive, tariffClient);
        verify(shipments, never()).put(any());
    }

    @Test
    void failedIndexWriteRemovesTheArchivedManifest() {
        doThrow(new RuntimeException("DynamoDB unavailable")).when(shipments).put(any());

        assertThatThrownBy(() -> service.register(manifest("TRF-2", "0.8"), RAW))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("DynamoDB unavailable");

        ArgumentCaptor<String> manifestKey = ArgumentCaptor.forClass(String.class);
        verify(archive).archive(manifestKey.capture(), eq(RAW));
        verify(archive).remove(manifestKey.getValue());
    }
}
