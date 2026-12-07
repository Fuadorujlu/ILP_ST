package de.campusshop.dispatch.service;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.BigRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Scale;
import net.jqwik.api.constraints.Size;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Relations between two registrations, so no expected price has to be computed.
 */
class DiscountMetamorphicTest {

    private static final long LAST_SECOND = 7 * 24 * 60 * 60 - 1;

    private DiscountFixture discountedBy(BigDecimal discountAmount) {
        DiscountFixture system = new DiscountFixture(new BigDecimal("4.50"));
        system.apply(discountAmount, DiscountFixture.START, DiscountFixture.START.plus(Duration.ofDays(7)));
        return system;
    }

    @Property
    void advancingTheClockInsideTheWindowKeepsTheCharge(@ForAll @BigRange(min = "0.01", max = "4.49") @Scale(2) BigDecimal discountAmount,
                                                        @ForAll @LongRange(min = 0, max = LAST_SECOND) long advance) {
        DiscountFixture system = discountedBy(discountAmount);
        BigDecimal atStart = system.effectiveCharge();

        system.now = DiscountFixture.START.plusSeconds(advance);

        assertThat(system.effectiveCharge()).isEqualTo(atStart);
    }

    @Property
    void largerDiscountNeverGivesAHigherPrice(@ForAll @BigRange(min = "0.01", max = "4.49") @Scale(2) BigDecimal first,
                                              @ForAll @BigRange(min = "0.01", max = "4.49") @Scale(2) BigDecimal second,
                                              @ForAll @BigRange(min = "0.1", max = "100.0") @Scale(1) BigDecimal weightKg) {
        BigDecimal withSmaller = discountedBy(first.min(second)).register(weightKg).totalCharge();
        BigDecimal withLarger = discountedBy(first.max(second)).register(weightKg).totalCharge();

        assertThat(withLarger).isLessThanOrEqualTo(withSmaller);
    }

    @Property
    void sameShipmentAtTwoTimesInsideTheWindowHasEqualTotals(
            @ForAll @BigRange(min = "0.01", max = "4.49") @Scale(2) BigDecimal discountAmount,
            @ForAll @Size(min = 1, max = 5) List<@BigRange(min = "0.1", max = "100.0") @Scale(1) BigDecimal> weights,
            @ForAll @LongRange(min = 0, max = LAST_SECOND) long firstTime,
            @ForAll @LongRange(min = 0, max = LAST_SECOND) long secondTime) {
        DiscountFixture system = discountedBy(discountAmount);
        BigDecimal[] parcels = weights.toArray(new BigDecimal[0]);

        system.now = DiscountFixture.START.plusSeconds(firstTime);
        BigDecimal firstTotal = system.register(parcels).totalCharge();
        system.now = DiscountFixture.START.plusSeconds(secondTime);
        BigDecimal secondTotal = system.register(parcels).totalCharge();

        assertThat(secondTotal).isEqualTo(firstTotal);
    }
}
