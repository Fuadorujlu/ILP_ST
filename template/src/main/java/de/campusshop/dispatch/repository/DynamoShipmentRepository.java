package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * DynamoDB implementation of {@link ShipmentRepository}. The table and both GSIs are pre-created by
 * the environment; never create them here. Use {@code GetItem} and {@code Query} only — no
 * {@code Scan}.
 *
 * <ul>
 *   <li>partition key {@code shipmentRef};</li>
 *   <li>{@code manifest-index}: partition key {@code manifestNo} (duplicate check);</li>
 *   <li>{@code carrier-dispatch-index}: partition key {@code carrierId}, sort key {@code dispatchDate}.</li>
 * </ul>
 *
 * <p>TODO (student): implement the five methods — see CW2 spec §4.2 and Appendix D.
 */
@Repository
@Profile("!inmemory")
public class DynamoShipmentRepository implements ShipmentRepository {

    static final String MANIFEST_INDEX = "manifest-index";
    static final String CARRIER_DISPATCH_INDEX = "carrier-dispatch-index";

    private final DynamoDbClient dynamo;
    private final String table;

    public DynamoShipmentRepository(DynamoDbClient dynamo, DispatchProperties properties) {
        this.dynamo = dynamo;
        this.table = properties.shipments().table();
    }

    @Override
    public void put(ShipmentItem item) {
        Map<String, AttributeValue> attributeValueMap = new HashMap<>();
        attributeValueMap.put("shipmentRef", AttributeValue.fromS(item.shipmentRef()));
        attributeValueMap.put("manifestNo", AttributeValue.fromS(item.manifestNo()));
        attributeValueMap.put("carrierId", AttributeValue.fromS(item.carrierId()));
        attributeValueMap.put("dispatchDate", AttributeValue.fromS(item.dispatchDate().toString()));
        attributeValueMap.put("registeredAt", AttributeValue.fromS(item.registeredAt().toString()));
        attributeValueMap.put("state", AttributeValue.fromS(item.state().name()));
        attributeValueMap.put("parcelCount", AttributeValue.fromN(String.valueOf(item.parcelCount())));
        attributeValueMap.put("totalCharge", AttributeValue.fromN(item.totalCharge().toPlainString()));
        attributeValueMap.put("manifestKey", AttributeValue.fromS(item.manifestKey()));

        PutItemRequest putItemRequest = PutItemRequest.builder().tableName(table).item(attributeValueMap).build();
        dynamo.putItem(putItemRequest);
    }

    @Override
    public Optional<ShipmentItem> get(String shipmentRef) {
        GetItemRequest getItemRequest = GetItemRequest.builder().tableName(table).key(Map.of("shipmentRef", AttributeValue.fromS(shipmentRef))).build();
        GetItemResponse getItemResponse = dynamo.getItem(getItemRequest);
        if(!getItemResponse.hasItem()){
            return Optional.empty();
        }
        else{
            Map<String, AttributeValue> mapItem = getItemResponse.item();
            ShipmentItem shipmentItem = toShipmentItem(mapItem);
            return Optional.of(shipmentItem);
        }
    }

    @Override
    public boolean manifestExists(String manifestNo) {
        QueryRequest queryRequest = QueryRequest.builder().tableName(table).indexName(MANIFEST_INDEX).keyConditionExpression("manifestNo = :m")
                        .expressionAttributeValues(Map.of(":m", AttributeValue.fromS(manifestNo))).limit(1).build();

        return (dynamo.query(queryRequest).count() > 0);
    }

    @Override
    public List<ShipmentItem> listByCarrier(String carrierId) {
        QueryRequest queryRequest = QueryRequest.builder().tableName(table).indexName(CARRIER_DISPATCH_INDEX).keyConditionExpression("carrierId = :c")
                .expressionAttributeValues(Map.of(":c", AttributeValue.fromS(carrierId))).scanIndexForward(true).build();
        List<ShipmentItem> shipmentItems = new ArrayList<>();
        for(Map<String, AttributeValue> item : dynamo.queryPaginator(queryRequest).items()){
            shipmentItems.add(toShipmentItem(item));
        }
        return shipmentItems;
    }

    @Override
    public void remove(String shipmentRef) {
        DeleteItemRequest deleteItemRequest = DeleteItemRequest.builder().tableName(table)
                .key(Map.of("shipmentRef", AttributeValue.fromS(shipmentRef))).build();

        dynamo.deleteItem(deleteItemRequest);
    }

    private ShipmentItem toShipmentItem(Map<String, AttributeValue> item) {
        ShipmentItem shipmentItem = new ShipmentItem(
                item.get("shipmentRef").s(),
                item.get("manifestNo").s(),
                item.get("carrierId").s(),
                LocalDate.parse(item.get("dispatchDate").s()),
                Instant.parse(item.get("registeredAt").s()),
                ShipmentState.valueOf(item.get("state").s()),
                Integer.parseInt(item.get("parcelCount").n()),
                new BigDecimal(item.get("totalCharge").n()),
                item.get("manifestKey").s()
        );
        return shipmentItem;
    }
}
