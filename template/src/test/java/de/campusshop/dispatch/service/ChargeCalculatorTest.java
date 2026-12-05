package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class ChargeCalculatorTest {

    private final ChargeCalculator calculator = new ChargeCalculator();

    @Test
    void chargesTheSpecExamples() {
        Tariff standard = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"));
        Tariff express = new Tariff("TRF-2", "Express", new BigDecimal("6.00"), new BigDecimal("2.00"), new BigDecimal("0.15"));

        assertThat(calculator.charge(standard, new BigDecimal("2.5"))).isEqualTo(new BigDecimal("8.25"));
        assertThat(calculator.charge(express, new BigDecimal("0.8"))).isEqualTo(new BigDecimal("8.74"));
    }

    @Test
    void roundsHalfUpToTwoDecimals() {
        // (1.00 + 0.50 × 0.25) × 1.00 = 1.125 -> 1.13 (half-even would give 1.12)
        Tariff tariff = new Tariff("TRF-9", "Economy", new BigDecimal("1.00"), new BigDecimal("0.50"), new BigDecimal("0.00"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("0.25"));

        assertThat(charge).isEqualTo(new BigDecimal("1.13"));
    }

    @Test
    void roundsDownJustBelowTheHalf() {
        // (1.00 + 0.50 × 0.249) × 1.00 = 1.1245 -> 1.12 (half-up only rounds the 5 up, not the 4)
        Tariff tariff = new Tariff("TRF-9", "Economy", new BigDecimal("1.00"), new BigDecimal("0.50"), new BigDecimal("0.00"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("0.249"));

        assertThat(charge).isEqualTo(new BigDecimal("1.12"));
    }

    @Test
    void alwaysReturnsTwoDecimals() {
        // a whole-number result still has scale 2, so the JSON and DynamoDB value is 10.00, not 10
        Tariff tariff = new Tariff("TRF-9", "Economy", new BigDecimal("4"), new BigDecimal("2"), new BigDecimal("0"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("3"));

        assertThat(charge).isEqualTo(new BigDecimal("10.00"));
        assertThat(charge.scale()).isEqualTo(2);
    }

    @Test
    void surchargeAppliesToTheBaseFeeAsWell() {
        // only the base fee: (5.00 + 1.00 × 0.01) × 1.20 = 6.012 -> 6.01; applying it to the weight part only would give 5.01
        Tariff tariff = new Tariff("TRF-9", "Freight", new BigDecimal("5.00"), new BigDecimal("1.00"), new BigDecimal("0.20"));

        BigDecimal charge = calculator.charge(tariff, new BigDecimal("0.01"));

        assertThat(charge).isEqualTo(new BigDecimal("6.01"));
    }

    @Test
    void zeroSurchargeLeavesTheNetPrice() {
        Tariff tariff = new Tariff("TRF-9", "Economy", new BigDecimal("3.00"), new BigDecimal("0.80"), BigDecimal.ZERO);

        assertThat(calculator.charge(tariff, new BigDecimal("10"))).isEqualTo(new BigDecimal("11.00"));
    }

    @Test
    void heavyParcelHasNoPrecisionLoss() {
        // (12.00 + 0.60 × 12345.678) × 1.08 = 8012.959344 -> 8012.96; exact BigDecimal, no double rounding
        Tariff freight = new Tariff("TRF-3", "Freight", new BigDecimal("12.00"), new BigDecimal("0.60"), new BigDecimal("0.08"));

        BigDecimal charge = calculator.charge(freight, new BigDecimal("12345.678"));

        assertThat(charge).isEqualTo(new BigDecimal("8012.96"));
    }
}
