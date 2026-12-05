package de.campusshop.dispatch.service;

import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Read and delete operations on registered shipments. Unknown shipments end in
 * {@code ShipmentNotFoundException} (404).
 * <p><b>Deletion policy:</b> delete method removes the shipment completely and answers
 * {@code 204 No Content}; the archived manifest is not retained. The shipment item is first read
 * from DynamoDB ({@code GetItem}) to get its {@code manifestKey}; an unknown {@code shipmentRef}
 * ends in 404 and nothing is deleted. Then the DynamoDB item is deleted, then the S3 object under
 * {@code manifestKey}. The index is deleted first so that a failed S3 delete can only leave an
 * unreferenced manifest behind, never a shipment item that points at a missing manifest.
 */
@Service
public class ShipmentQueryService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentQueryService.class);

    private final ShipmentRepository shipments;
    private final ManifestArchive archive;
    private final ManifestMapper mapper;

    public ShipmentQueryService(ShipmentRepository shipments, ManifestArchive archive, ManifestMapper mapper) {
        this.shipments = shipments;
        this.archive = archive;
        this.mapper = mapper;
    }

    public ShipmentSummary find(String shipmentRef) {
        Optional<ShipmentItem> shipmentItem =  shipments.get(shipmentRef);
        if(shipmentItem.isPresent()) {
            return mapper.toSummary(shipmentItem.get());
        }
        else{
            throw new ShipmentNotFoundException(shipmentRef);
        }
    }

    /** Oldest dispatchDate first. */
    public List<ShipmentSummary> listByCarrier(String carrierId) {
        List<ShipmentSummary> shipmentSummaries = shipments.listByCarrier(carrierId)
                .stream()
                .map(mapper::toSummary)
                .toList();

        return shipmentSummaries;
    }

    /** The archived manifest bytes. */
    public byte[] manifest(String shipmentRef) {
        Optional<ShipmentItem> shipmentItem = shipments.get(shipmentRef);
        if(shipmentItem.isEmpty()) {
            throw new ShipmentNotFoundException(shipmentRef);
        }
        else{
            Optional<byte[]> archiveManifest = archive.fetch(shipmentItem.get().manifestKey());
            if(archiveManifest.isPresent()) {
                return archiveManifest.get();
            }
            else{
                log.error("Could not find archive manifest for {}" , shipmentRef);
                throw new ShipmentNotFoundException(shipmentRef);
            }
        }
    }

    public void delete(String shipmentRef) {
        Optional<ShipmentItem> shipmentItem = shipments.get(shipmentRef);
        if(shipmentItem.isEmpty()) {
            throw new ShipmentNotFoundException(shipmentRef);
        }
        shipments.remove(shipmentRef);
        archive.remove(shipmentItem.get().manifestKey());
        log.info("Deleted shipment {}", shipmentRef);
    }
}
