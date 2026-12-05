package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.SimulationTariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.repository.InMemoryManifestArchive;
import de.campusshop.dispatch.repository.InMemoryShipmentRepository;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ShipmentRegistrationService} under concurrent registrations, with the in-memory archive and
 * repository and simulated tariffs. The duplicate check (§3.3 step 2) and the write (step 7) are two
 * separate calls, so two requests for the same manifestNo can both pass the check.
 */
class ShipmentRegistrationConcurrencyTest {

    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final byte[] RAW = "{}".getBytes(StandardCharsets.UTF_8);

    private final InMemoryShipmentRepository stored = new InMemoryShipmentRepository();
    private final InMemoryManifestArchive archive = new InMemoryManifestArchive();

    private static DispatchManifest manifest(String manifestNo) {
        DispatchManifest manifest = new DispatchManifest(
                manifestNo,
                new CarrierDto(CARRIER_ID, "Campus Couriers", "ops@campus-couriers.example"),
                LocalDate.parse("2026-11-20"),
                "EDI-01",
                List.of(new ParcelDto("TRF-1", new BigDecimal("2.5")))
        );
        return manifest;
    }

    private ShipmentRegistrationService service(ShipmentRepository shipments) {
        return new ShipmentRegistrationService(shipments, archive, new SimulationTariffClient(), new ChargeCalculator(),
                new ManifestMapper(), Clock.systemUTC());
    }

    /**
     * Lets every thread finish the duplicate check before any of them writes, which is the worst
     * interleaving. Without it the race is real but only shows up now and then.
     */
    private ShipmentRepository checkThenWaitForTheOthers(int threads) {
        CyclicBarrier allChecked = new CyclicBarrier(threads);
        return new ShipmentRepository() {
            @Override
            public void put(ShipmentItem item) {
                stored.put(item);
            }

            @Override
            public Optional<ShipmentItem> get(String shipmentRef) {
                return stored.get(shipmentRef);
            }

            @Override
            public boolean manifestExists(String manifestNo) {
                boolean exists = stored.manifestExists(manifestNo);
                try {
                    allChecked.await(5, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return exists;
            }

            @Override
            public List<ShipmentItem> listByCarrier(String carrierId) {
                return stored.listByCarrier(carrierId);
            }

            @Override
            public void remove(String shipmentRef) {
                stored.remove(shipmentRef);
            }
        };
    }

    private List<Future<ShipmentRecord>> registerInParallel(ShipmentRegistrationService service, List<String> manifestNos)
            throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(manifestNos.size());
        try {
            List<Callable<ShipmentRecord>> calls = new ArrayList<>();
            for (String manifestNo : manifestNos) {
                calls.add(() -> service.register(manifest(manifestNo), RAW));
            }
            return pool.invokeAll(calls, 10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void differentManifestsRegisteredAtTheSameTimeAllSucceed() throws Exception {
        List<String> manifestNos = List.of(
                "0a1b2c3d-0000-4a6b-8c7d-000000000011",
                "0a1b2c3d-0000-4a6b-8c7d-000000000012",
                "0a1b2c3d-0000-4a6b-8c7d-000000000013",
                "0a1b2c3d-0000-4a6b-8c7d-000000000014"
        );

        List<Future<ShipmentRecord>> results = registerInParallel(service(checkThenWaitForTheOthers(4)), manifestNos);

        HashSet<String> shipmentRefs = new HashSet<>();
        for (Future<ShipmentRecord> result : results) {
            ShipmentRecord record = result.get();
            shipmentRefs.add(record.shipmentRef());
            assertThat(archive.fetch(record.manifestKey())).contains(RAW);
        }
        assertThat(shipmentRefs).hasSize(4);
        assertThat(stored.listByCarrier(CARRIER_ID)).hasSize(4);
    }

    @Test
    @Disabled("BUG: duplicate check is check-then-act (manifestExists, then put) with no conditional write or lock; "
            + "two concurrent POSTs with the same manifestNo both get 201 and two items/S3 objects are stored")
    void sameManifestRegisteredTwiceAtTheSameTimeIsStoredOnce() throws Exception {
        String manifestNo = "6d5c4b3a-2f1e-4d0c-9b8a-7f6e5d4c3b2b";

        List<Future<ShipmentRecord>> results = registerInParallel(service(checkThenWaitForTheOthers(2)),
                List.of(manifestNo, manifestNo));

        int created = 0;
        int duplicates = 0;
        for (Future<ShipmentRecord> result : results) {
            try {
                result.get();
                created++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(DuplicateManifestException.class);
                duplicates++;
            }
        }
        assertThat(created).isEqualTo(1);
        assertThat(duplicates).isEqualTo(1);
        assertThat(stored.listByCarrier(CARRIER_ID)).hasSize(1);
    }
}
