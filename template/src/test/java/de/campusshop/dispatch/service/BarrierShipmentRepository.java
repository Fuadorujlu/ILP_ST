package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.repository.ShipmentRepository;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Holds every {@code manifestExists} call until two threads have reached it, so both registrations
 * pass the duplicate check before either one writes.
 */
class BarrierShipmentRepository implements ShipmentRepository {

    private final ShipmentRepository delegate;
    private final CyclicBarrier barrier = new CyclicBarrier(2);

    BarrierShipmentRepository(ShipmentRepository delegate) {
        this.delegate = delegate;
    }

    @Override
    public boolean manifestExists(String manifestNo) {
        try {
            barrier.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (BrokenBarrierException | TimeoutException e) {
            // the other thread never got here (e.g. registration is locked), so carry on alone
        }
        return delegate.manifestExists(manifestNo);
    }

    @Override
    public void put(ShipmentItem item) {
        delegate.put(item);
    }

    @Override
    public Optional<ShipmentItem> get(String shipmentRef) {
        return delegate.get(shipmentRef);
    }

    @Override
    public List<ShipmentItem> listByCarrier(String carrierId) {
        return delegate.listByCarrier(carrierId);
    }

    @Override
    public void remove(String shipmentRef) {
        delegate.remove(shipmentRef);
    }
}
