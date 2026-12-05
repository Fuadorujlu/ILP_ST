package de.campusshop.dispatch.client;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Invariants of the simulated catalog (jqwik): exactly TRF-1 … TRF-500 are known, and every known
 * tariff stays inside its tier's price band.
 */
class SimulationTariffClientPropertyTest {

    private static final List<String> NAMES = List.of("Economy", "Standard", "Express", "Freight");

    private final SimulationTariffClient client = new SimulationTariffClient();

    @Property
    void everyCodeInTheCatalogIsKnownWithItsTier(@ForAll @IntRange(min = 1, max = 500) int n) {
        var tariff = client.findTariff("TRF-" + n);

        assertThat(tariff).isPresent();
        assertThat(tariff.get().code()).isEqualTo("TRF-" + n);
        assertThat(tariff.get().serviceName()).isEqualTo(NAMES.get(n % 4));
    }

    @Property
    void feesStayInsideTheirBand(@ForAll @IntRange(min = 1, max = 500) int n) {
        var tariff = client.findTariff("TRF-" + n).orElseThrow();

        // the step adds at most 0.90 to the base fee and 0.20 to the price per kg
        assertThat(tariff.baseFee()).isBetween(new BigDecimal("3.00"), new BigDecimal("12.90"));
        assertThat(tariff.pricePerKg()).isBetween(new BigDecimal("0.60"), new BigDecimal("2.20"));
        assertThat(tariff.fuelSurchargeRate()).isBetween(new BigDecimal("0.05"), new BigDecimal("0.15"));
        assertThat(tariff.baseFee().scale()).isEqualTo(2);
    }

    @Property
    void codesAboveTheCatalogAreUnknown(@ForAll @IntRange(min = 501, max = 1_000_000) int n) {
        assertThat(client.findTariff("TRF-" + n)).isEmpty();
    }

    @Property
    void zeroAndLeadingZerosOfZeroAreUnknown(@ForAll @IntRange(min = 1, max = 6) int zeros) {
        assertThat(client.findTariff("TRF-" + "0".repeat(zeros))).isEmpty();
    }
}
