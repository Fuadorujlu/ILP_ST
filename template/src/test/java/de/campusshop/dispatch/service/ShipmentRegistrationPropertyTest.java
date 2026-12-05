package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.SimulationTariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.InMemoryManifestArchive;
import de.campusshop.dispatch.repository.InMemoryShipmentRepository;
import de.campusshop.dispatch.repository.ManifestKeys;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.From;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Invariants of a registration over generated manifests (jqwik): the totals of spec §3.3 step 6, the
 * UNRATED rules of §3.4 and the one-object-one-item rule of §4.0. Tariff codes above TRF-500 are
 * unknown to the simulated tariff service, so the generated manifests mix RATED and UNRATED parcels.
 */
class ShipmentRegistrationPropertyTest {

    private static final byte[] RAW = "{\"carrierInternalNotes\":\"kept\"}".getBytes(StandardCharsets.UTF_8);

    @Provide
    Arbitrary<ParcelDto> parcels() {
        Arbitrary<String> codes = Arbitraries.integers().between(1, 600).map(n -> "TRF-" + n);
        Arbitrary<BigDecimal> weights = Arbitraries.bigDecimals().between(new BigDecimal("0.001"), new BigDecimal("500")).ofScale(3);
        return Combinators.combine(codes, weights).as(ParcelDto::new);
    }

    private static DispatchManifest manifest(String carrierId, List<ParcelDto> parcels) {
        DispatchManifest manifest = new DispatchManifest(
                UUID.randomUUID().toString(),
                new CarrierDto(carrierId, "Campus Couriers", "ops@campus-couriers.example"),
                LocalDate.parse("2026-11-20"),
                "EDI-01",
                parcels
        );
        return manifest;
    }

    @Property(tries = 200)
    void totalIsTheSumOfTheRatedChargesAndEveryParcelIsCounted(
            @ForAll @Size(min = 1, max = 20) List<@From("parcels") ParcelDto> parcels) {
        InMemoryShipmentRepository shipments = new InMemoryShipmentRepository();
        SimulationTariffClient tariffs = new SimulationTariffClient();
        ChargeCalculator calculator = new ChargeCalculator();
        ShipmentRegistrationService service = new ShipmentRegistrationService(shipments, new InMemoryManifestArchive(),
                tariffs, calculator, new ManifestMapper(), Clock.systemUTC());

        ShipmentRecord record = service.register(manifest(UUID.randomUUID().toString(), parcels), RAW);

        BigDecimal expectedTotal = new BigDecimal("0.00");
        for (int i = 0; i < parcels.size(); i++) {
            ParcelDto parcel = parcels.get(i);
            ParcelCharge charge = record.parcels().get(i);
            assertThat(charge.parcelNo()).isEqualTo(i + 1);
            assertThat(charge.tariffCode()).isEqualTo(parcel.tariffCode());
            assertThat(charge.weightKg()).isEqualByComparingTo(parcel.weightKg());
            Tariff tariff = tariffs.findTariff(parcel.tariffCode()).orElse(null);
            if (tariff == null) {
                assertThat(charge.rating()).isEqualTo(Rating.UNRATED);
                assertThat(charge.charge()).isNull();
                assertThat(charge.baseFee()).isNull();
            } else {
                assertThat(charge.rating()).isEqualTo(Rating.RATED);
                assertThat(charge.charge()).isEqualTo(calculator.charge(tariff, parcel.weightKg()));
                expectedTotal = expectedTotal.add(charge.charge());
            }
        }
        assertThat(record.parcelCount()).isEqualTo(parcels.size());
        assertThat(record.parcels()).hasSize(parcels.size());
        assertThat(record.totalCharge()).isEqualTo(expectedTotal);
        assertThat(record.totalCharge().scale()).isEqualTo(2);
        assertThat(shipments.get(record.shipmentRef()).map(ShipmentItem::totalCharge)).contains(expectedTotal);
    }

    @Property(tries = 100)
    void oneRegistrationWritesOneObjectUnderTheSpecKeyAndOneItemPointingAtIt(
            @ForAll @Size(min = 1, max = 5) List<@From("parcels") ParcelDto> parcels) {
        String carrierId = UUID.randomUUID().toString();
        InMemoryShipmentRepository shipments = new InMemoryShipmentRepository();
        InMemoryManifestArchive archive = new InMemoryManifestArchive();
        ShipmentRegistrationService service = new ShipmentRegistrationService(shipments, archive, new SimulationTariffClient(),
                new ChargeCalculator(), new ManifestMapper(), Clock.systemUTC());

        ShipmentRecord record = service.register(manifest(carrierId, parcels), RAW);

        assertThat(record.manifestKey()).isEqualTo(ManifestKeys.keyFor(carrierId, record.shipmentRef()));
        assertThat(archive.fetch(record.manifestKey())).contains(RAW);
        assertThat(shipments.listByCarrier(carrierId)).singleElement()
                .extracting(ShipmentItem::manifestKey).isEqualTo(record.manifestKey());
    }
}
