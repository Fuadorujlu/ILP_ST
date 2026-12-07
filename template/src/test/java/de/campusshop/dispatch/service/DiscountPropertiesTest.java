package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Discount;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.BigRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Scale;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Properties of the effective charge for any valid discount.
 */
class DiscountPropertiesTest {

    private static final long DAY = 24 * 60 * 60;

    @Provide
    Arbitrary<Discount> validDiscounts() {
        Arbitrary<Long> durations = Arbitraries.longs().between(DAY, 7 * DAY);
        return Arbitraries.integers().between(2, 100_000).flatMap(originalCents ->
                Combinators.combine(Arbitraries.integers().between(1, originalCents - 1), durations)
                        .as((discountCents, seconds) -> new Discount(
                                DiscountFixture.TARIFF_CODE,
                                BigDecimal.valueOf(originalCents, 2),
                                BigDecimal.valueOf(discountCents, 2),
                                DiscountFixture.START,
                                DiscountFixture.START.plusSeconds(seconds))));
    }

    private DiscountFixture withApplied(Discount discount) {
        DiscountFixture system = new DiscountFixture(discount.originalCharge());
        system.apply(discount.discountAmount(), discount.validFrom(), discount.validUntil());
        return system;
    }

    private Instant insideWindow(Discount discount, long offset) {
        return discount.validFrom().plusSeconds(offset % Duration.between(discount.validFrom(), discount.validUntil()).toSeconds());
    }

    @Property
    void effectiveChargeIsBetweenOneCentAndTheOriginal(@ForAll("validDiscounts") Discount discount,
                                                       @ForAll @LongRange(min = 0, max = 7 * DAY) long offset,
                                                       @ForAll @BigRange(min = "0.01", max = "1000.00") @Scale(2) BigDecimal liveBaseFee) {
        DiscountFixture system = withApplied(discount);
        system.setBaseFee(liveBaseFee);
        system.now = insideWindow(discount, offset);

        assertThat(system.effectiveCharge()).isBetween(new BigDecimal("0.01"), discount.originalCharge());
    }

    @Property
    void outsideTheWindowTheLivePriceIsUsed(@ForAll("validDiscounts") Discount discount,
                                            @ForAll boolean beforeStart,
                                            @ForAll @LongRange(min = 0, max = 30 * DAY) long distance,
                                            @ForAll @BigRange(min = "0.01", max = "1000.00") @Scale(2) BigDecimal liveBaseFee) {
        DiscountFixture system = withApplied(discount);
        system.setBaseFee(liveBaseFee);
        system.now = beforeStart
                ? discount.validFrom().minusSeconds(distance + 1)
                : discount.validUntil().plusSeconds(distance);

        assertThat(system.effectiveCharge()).isEqualByComparingTo(liveBaseFee);
    }

    @Property
    void validDiscountNeverRaisesThePrice(@ForAll("validDiscounts") Discount discount,
                                          @ForAll @LongRange(min = 0, max = 7 * DAY) long offset,
                                          @ForAll @BigRange(min = "0.1", max = "100.0") @Scale(1) BigDecimal weightKg) {
        DiscountFixture undiscounted = new DiscountFixture(discount.originalCharge());
        DiscountFixture discounted = withApplied(discount);
        discounted.now = insideWindow(discount, offset);

        assertThat(discounted.register(weightKg).totalCharge())
                .isLessThanOrEqualTo(undiscounted.register(weightKg).totalCharge());
    }
}
