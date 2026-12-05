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
}
