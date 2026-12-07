package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DiscountRequest;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Discount;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.DiscountRepository;
import de.campusshop.dispatch.repository.InMemoryDiscountRepository;
import de.campusshop.dispatch.repository.InMemoryManifestArchive;
import de.campusshop.dispatch.repository.InMemoryShipmentRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

/**
 * The real discount and registration services on the in-memory stores, with a clock and one tariff
 * that a test can change.
 */
class DiscountFixture {

    static final String TARIFF_CODE = "TRF-1";
    static final Instant START = Instant.parse("2026-11-20T09:15:00Z");

    Instant now = START;
    Tariff tariff;

    final Clock clock = new Clock() {
        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    };
    final DiscountRepository discounts = new InMemoryDiscountRepository();
    final DiscountService discountService;
    final ShipmentRegistrationService registration;

    DiscountFixture(BigDecimal baseFee) {
        setBaseFee(baseFee);
        TariffClient tariffClient = code -> Optional.of(tariff);
        discountService = new DiscountService(discounts, tariffClient, clock);
        registration = new ShipmentRegistrationService(new InMemoryShipmentRepository(), new InMemoryManifestArchive(),
                tariffClient, new ChargeCalculator(), new ManifestMapper(), clock, discounts);
    }

    void setBaseFee(BigDecimal baseFee) {
        tariff = new Tariff(TARIFF_CODE, "Standard", baseFee, new BigDecimal("1.20"), new BigDecimal("0.10"));
    }

    Discount apply(BigDecimal discountAmount, Instant validFrom, Instant validUntil) {
        return discountService.apply(new DiscountRequest(TARIFF_CODE, discountAmount, validFrom, validUntil));
    }

    ShipmentRecord register(BigDecimal... weights) {
        DispatchManifest manifest = new DispatchManifest(
                UUID.randomUUID().toString(),
                new CarrierDto("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "Campus Couriers", "ops@campus-couriers.example"),
                LocalDate.parse("2026-11-20"),
                "EDI-01",
                Arrays.stream(weights).map(weight -> new ParcelDto(TARIFF_CODE, weight)).toList()
        );
        return registration.register(manifest, new byte[0]);
    }

    /** The baseFee a parcel registered now is priced with. */
    BigDecimal effectiveCharge() {
        return register(BigDecimal.ONE).parcels().get(0).baseFee();
    }
}
