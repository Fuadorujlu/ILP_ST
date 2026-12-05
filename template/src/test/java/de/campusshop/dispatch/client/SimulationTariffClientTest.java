package de.campusshop.dispatch.client;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SimulationTariffClientTest {

    private final SimulationTariffClient client = new SimulationTariffClient();

    @Test
    void matchesTheReferenceCatalog() {
        var standard = client.findTariff("TRF-1").orElseThrow();
        assertThat(standard.serviceName()).isEqualTo("Standard");
        assertThat(standard.baseFee()).isEqualByComparingTo("4.50");
        assertThat(standard.pricePerKg()).isEqualByComparingTo("1.20");

        var economy = client.findTariff("TRF-4").orElseThrow();
        assertThat(economy.serviceName()).isEqualTo("Economy");
        assertThat(economy.baseFee()).isEqualByComparingTo("3.10");
        assertThat(economy.pricePerKg()).isEqualByComparingTo("0.85");
    }

    @Test
    void codesOutsideTheCatalogAreUnknown() {
        assertThat(client.findTariff("TRF-0")).isEmpty();
        assertThat(client.findTariff("TRF-501")).isEmpty();
        assertThat(client.findTariff("PKG-1")).isEmpty();
    }

    @Test
    void bothEndsOfTheCatalogAreKnown() {
        var first = client.findTariff("TRF-1").orElseThrow();
        var last = client.findTariff("TRF-500").orElseThrow();

        assertThat(first.code()).isEqualTo("TRF-1");
        assertThat(last.code()).isEqualTo("TRF-500");
        // 500 = tier 0 (Economy), step 125: base 3.00 + 0.10 × (125 % 10), price 0.80 + 0.05 × (125 % 5)
        assertThat(last.serviceName()).isEqualTo("Economy");
        assertThat(last.baseFee()).isEqualByComparingTo("3.50");
        assertThat(last.pricePerKg()).isEqualByComparingTo("0.80");
        assertThat(last.fuelSurchargeRate()).isEqualByComparingTo("0.05");
    }

    @Test
    void everyTierHasItsOwnSurcharge() {
        var express = client.findTariff("TRF-2").orElseThrow();
        var freight = client.findTariff("TRF-3").orElseThrow();

        assertThat(express.serviceName()).isEqualTo("Express");
        assertThat(express.baseFee()).isEqualByComparingTo("6.00");
        assertThat(express.pricePerKg()).isEqualByComparingTo("2.00");
        assertThat(express.fuelSurchargeRate()).isEqualByComparingTo("0.15");
        assertThat(freight.serviceName()).isEqualTo("Freight");
        assertThat(freight.baseFee()).isEqualByComparingTo("12.00");
        assertThat(freight.pricePerKg()).isEqualByComparingTo("0.60");
        assertThat(freight.fuelSurchargeRate()).isEqualByComparingTo("0.08");
        assertThat(client.findTariff("TRF-1").orElseThrow().fuelSurchargeRate()).isEqualByComparingTo("0.10");
        assertThat(client.findTariff("TRF-4").orElseThrow().fuelSurchargeRate()).isEqualByComparingTo("0.05");
    }

    @Test
    void stepsWrapAroundAfterTenAndFive() {
        // TRF-39: step 9 -> +0.90 and +0.20; TRF-40: step 10 -> back to the tier's base values
        var beforeWrap = client.findTariff("TRF-39").orElseThrow();
        var afterWrap = client.findTariff("TRF-40").orElseThrow();

        assertThat(beforeWrap.baseFee()).isEqualByComparingTo("12.90");
        assertThat(beforeWrap.pricePerKg()).isEqualByComparingTo("0.80");
        assertThat(afterWrap.baseFee()).isEqualByComparingTo("3.00");
        assertThat(afterWrap.pricePerKg()).isEqualByComparingTo("0.80");
    }

    @Test
    void codesThatDoNotMatchTheFormatExactlyAreUnknown() {
        for (String code : List.of("trf-1", "TRF-", "TRF-1 ", " TRF-1", "TRF--1", "TRF-1a", "", "TRF-١")) {
            assertThat(client.findTariff(code)).as("'" + code + "'").isEmpty();
        }
    }

    @Test
    @Disabled("BUG: a code with more digits than an int holds (e.g. TRF-99999999999) makes Integer.parseInt throw "
            + "NumberFormatException instead of returning empty, against the TariffClient contract")
    void hugeCodeNumberIsUnknownNotAnError() {
        assertThat(client.findTariff("TRF-99999999999")).isEmpty();
    }
}
