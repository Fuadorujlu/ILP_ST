package de.campusshop.dispatch.mapper;

import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ManifestMapperTest {

    private final ManifestMapper mapper = new ManifestMapper();

    private final Tariff standard = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"));

    private final ShipmentItem item = new ShipmentItem(
            "1f2e3d4c-5b6a-4789-8abc-def012345678",
            "4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
            "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b",
            LocalDate.parse("2026-11-20"),
            Instant.parse("2026-11-20T09:15:00Z"),
            ShipmentState.REGISTERED,
            2,
            new BigDecimal("8.25"),
            "manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json"
    );

    @Test
    void mapsTheTariffResponseToTheInternalTariff() {
        TariffResponse response = new TariffResponse("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"),
                new BigDecimal("0.10"), 2);

        Tariff tariff = mapper.toTariff(response);

        assertThat(tariff).isEqualTo(standard);
    }

    @Test
    void ratedParcelCarriesTheTariffAndTheCharge() {
        RatedParcel parcel = new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), standard, new BigDecimal("8.25"));

        ParcelCharge charge = mapper.toParcelCharge(parcel);

        assertThat(charge).isEqualTo(new ParcelCharge(1, "TRF-1", "Standard", new BigDecimal("2.5"), new BigDecimal("4.50"),
                new BigDecimal("1.20"), new BigDecimal("0.10"), new BigDecimal("8.25"), Rating.RATED));
    }

    @Test
    void unratedParcelHasNullTariffFieldsAndCharge() {
        RatedParcel parcel = new RatedParcel(2, "TRF-350", new BigDecimal("1.0"), null, null);

        ParcelCharge charge = mapper.toParcelCharge(parcel);

        assertThat(charge).isEqualTo(new ParcelCharge(2, "TRF-350", null, new BigDecimal("1.0"), null, null, null, null,
                Rating.UNRATED));
    }

    @Test
    void recordAndSummaryCopyTheStoredItem() {
        List<RatedParcel> parcels = List.of(
                new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), standard, new BigDecimal("8.25")),
                new RatedParcel(2, "TRF-350", new BigDecimal("1.0"), null, null)
        );

        ShipmentRecord record = mapper.toRecord(item, parcels);
        ShipmentSummary summary = mapper.toSummary(item);

        assertThat(record.shipmentRef()).isEqualTo(item.shipmentRef());
        assertThat(record.totalCharge()).isEqualTo(item.totalCharge());
        assertThat(record.manifestKey()).isEqualTo(item.manifestKey());
        assertThat(record.parcels()).hasSize(2);
        assertThat(record.parcels().get(1).rating()).isEqualTo(Rating.UNRATED);

        assertThat(summary).isEqualTo(new ShipmentSummary(
                item.shipmentRef(),
                item.manifestNo(),
                item.carrierId(),
                item.dispatchDate(),
                item.registeredAt(),
                item.state(),
                item.parcelCount(),
                item.totalCharge(),
                item.manifestKey()
        ));
    }

    @Test
    void recordCopiesEveryStoredFieldAndKeepsTheParcelOrder() {
        List<RatedParcel> parcels = List.of(
                new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), standard, new BigDecimal("8.25")),
                new RatedParcel(2, "TRF-350", new BigDecimal("1.0"), null, null),
                new RatedParcel(3, "TRF-1", new BigDecimal("0.5"), standard, new BigDecimal("5.61"))
        );

        ShipmentRecord record = mapper.toRecord(item, parcels);

        assertThat(record.manifestNo()).isEqualTo(item.manifestNo());
        assertThat(record.carrierId()).isEqualTo(item.carrierId());
        assertThat(record.dispatchDate()).isEqualTo(item.dispatchDate());
        assertThat(record.registeredAt()).isEqualTo(item.registeredAt());
        assertThat(record.state()).isEqualTo(item.state());
        assertThat(record.parcelCount()).isEqualTo(item.parcelCount());
        assertThat(record.parcels()).extracting(ParcelCharge::parcelNo).containsExactly(1, 2, 3);
        assertThat(record.parcels()).extracting(ParcelCharge::rating)
                .containsExactly(Rating.RATED, Rating.UNRATED, Rating.RATED);
        assertThat(record.parcels().get(2).charge()).isEqualByComparingTo("5.61");
    }

    @Test
    void recordWithoutParcelsHasAnEmptyList() {
        ShipmentRecord record = mapper.toRecord(item, List.of());

        assertThat(record.parcels()).isNotNull().isEmpty();
    }

    @Test
    void transitDaysIsNotPartOfTheInternalTariff() {
        // the same tariff with a different transitDays maps to an equal Tariff
        TariffResponse slow = new TariffResponse("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"),
                new BigDecimal("0.10"), 9);

        assertThat(mapper.toTariff(slow)).isEqualTo(standard);
    }

    @Test
    void ratingFollowsTheTariffNotTheCharge() {
        assertThat(new RatedParcel(1, "TRF-1", BigDecimal.ONE, standard, new BigDecimal("5.61")).rating()).isEqualTo(Rating.RATED);
        assertThat(new RatedParcel(1, "TRF-1", BigDecimal.ONE, null, null).rating()).isEqualTo(Rating.UNRATED);
    }
}
