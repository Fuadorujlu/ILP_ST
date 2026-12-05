package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Invariants of {@link ChargeCalculator} over generated tariffs and weights (jqwik). The examples in
 * {@link ChargeCalculatorTest} pin the exact values; these check the rules hold for every input.
 */
class ChargeCalculatorPropertyTest {

    private static final BigDecimal HALF_A_CENT = new BigDecimal("0.005");

    private final ChargeCalculator calculator = new ChargeCalculator();

    @Provide
    Arbitrary<Tariff> tariffs() {
        Arbitrary<BigDecimal> baseFees = Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("100")).ofScale(2);
        Arbitrary<BigDecimal> pricesPerKg = Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("20")).ofScale(2);
        Arbitrary<BigDecimal> surcharges = Arbitraries.bigDecimals().between(BigDecimal.ZERO, BigDecimal.ONE).ofScale(2);
        return baseFees.flatMap(baseFee -> pricesPerKg.flatMap(pricePerKg -> surcharges.map(rate ->
                new Tariff("TRF-1", "Standard", baseFee, pricePerKg, rate))));
    }

    @Provide
    Arbitrary<BigDecimal> weights() {
        return Arbitraries.bigDecimals().between(new BigDecimal("0.001"), new BigDecimal("1000")).ofScale(3);
    }

    private static BigDecimal unrounded(Tariff tariff, BigDecimal weightKg) {
        return tariff.baseFee().add(tariff.pricePerKg().multiply(weightKg)).multiply(BigDecimal.ONE.add(tariff.fuelSurchargeRate()));
    }

    @Property
    void chargeHasTwoDecimalsAndIsWithinHalfACentOfTheExactPrice(@ForAll("tariffs") Tariff tariff,
                                                                 @ForAll("weights") BigDecimal weightKg) {
        BigDecimal charge = calculator.charge(tariff, weightKg);

        assertThat(charge.scale()).isEqualTo(2);
        assertThat(charge.subtract(unrounded(tariff, weightKg)).abs()).isLessThanOrEqualTo(HALF_A_CENT);
    }

    @Property
    void roundedChargeIsNeverHalfACentBelowTheExactPrice(@ForAll("tariffs") Tariff tariff, @ForAll("weights") BigDecimal weightKg) {
        BigDecimal exact = unrounded(tariff, weightKg);
        BigDecimal charge = calculator.charge(tariff, weightKg);

        // half-up: an exact .5 cent goes up, so the exact price is always strictly less than half a cent above the charge
        assertThat(exact.subtract(charge)).isLessThan(HALF_A_CENT);
    }

    @Property
    void heavierParcelNeverCostsLess(@ForAll("tariffs") Tariff tariff, @ForAll("weights") BigDecimal lighter,
                                     @ForAll("weights") BigDecimal extra) {
        BigDecimal heavier = lighter.add(extra);

        assertThat(calculator.charge(tariff, heavier)).isGreaterThanOrEqualTo(calculator.charge(tariff, lighter));
    }

    @Property
    void surchargeNeverLowersThePrice(@ForAll("tariffs") Tariff tariff, @ForAll("weights") BigDecimal weightKg) {
        Tariff withoutSurcharge = new Tariff(tariff.code(), tariff.serviceName(), tariff.baseFee(), tariff.pricePerKg(),
                BigDecimal.ZERO);

        assertThat(calculator.charge(tariff, weightKg)).isGreaterThanOrEqualTo(calculator.charge(withoutSurcharge, weightKg));
    }

    @Property
    void chargeIsNeverBelowTheBaseFee(@ForAll("tariffs") Tariff tariff, @ForAll("weights") BigDecimal weightKg) {
        assertThat(calculator.charge(tariff, weightKg)).isGreaterThanOrEqualTo(tariff.baseFee());
    }
}
