package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.paginators.QueryIterable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DynamoShipmentRepository} against a mocked {@link DynamoDbClient}: checks the attribute
 * types, the indexes used and that no lookup is a Scan.
 */
@ExtendWith(MockitoExtension.class)
class DynamoShipmentRepositoryTest {

    private static final String TABLE = "campusshop-shipments";
    private static final String CARRIER_ID = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";

    @Mock
    private DynamoDbClient dynamo;

    private DynamoShipmentRepository repository;

    private final ShipmentItem item = shipment("1f2e3d4c-5b6a-4789-8abc-def012345678", "2026-11-20");

    @BeforeEach
    void setUp() {
        DispatchProperties properties = new DispatchProperties(
                new DispatchProperties.Archive("campusshop-dispatch-manifests"),
                new DispatchProperties.Shipments(TABLE),
                null
        );
        repository = new DynamoShipmentRepository(dynamo, properties);
    }

    private static ShipmentItem shipment(String shipmentRef, String dispatchDate) {
        ShipmentItem shipmentItem = new ShipmentItem(
                shipmentRef,
                "manifest-" + shipmentRef,
                CARRIER_ID,
                LocalDate.parse(dispatchDate),
                Instant.parse("2026-11-20T09:15:00Z"),
                ShipmentState.REGISTERED,
                2,
                new BigDecimal("16.99"),
                "manifests/" + CARRIER_ID + "/" + shipmentRef + ".json"
        );
        return shipmentItem;
    }

    private Map<String, AttributeValue> storedAttributes(ShipmentItem shipmentItem) {
        repository.put(shipmentItem);
        ArgumentCaptor<PutItemRequest> request = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamo, atLeastOnce()).putItem(request.capture());
        return request.getValue().item();
    }

    @Test
    void putWritesOneItemWithTheSpecAttributeTypes() {
        repository.put(item);

        ArgumentCaptor<PutItemRequest> request = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamo).putItem(request.capture());
        Map<String, AttributeValue> attributes = request.getValue().item();
        assertThat(request.getValue().tableName()).isEqualTo(TABLE);
        assertThat(attributes.get("shipmentRef").s()).isEqualTo(item.shipmentRef());
        assertThat(attributes.get("manifestNo").s()).isEqualTo(item.manifestNo());
        assertThat(attributes.get("carrierId").s()).isEqualTo(CARRIER_ID);
        assertThat(attributes.get("dispatchDate").s()).isEqualTo("2026-11-20");
        assertThat(attributes.get("registeredAt").s()).isEqualTo("2026-11-20T09:15:00Z");
        assertThat(attributes.get("state").s()).isEqualTo("REGISTERED");
        assertThat(attributes.get("parcelCount").n()).isEqualTo("2");
        assertThat(attributes.get("totalCharge").n()).isEqualTo("16.99");
        assertThat(attributes.get("manifestKey").s()).isEqualTo(item.manifestKey());
    }

    @Test
    void getReadsTheItemBackByItsKey() {
        Map<String, AttributeValue> attributes = storedAttributes(item);
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().item(attributes).build());

        assertThat(repository.get(item.shipmentRef())).contains(item);

        ArgumentCaptor<GetItemRequest> request = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(dynamo).getItem(request.capture());
        assertThat(request.getValue().key().get("shipmentRef").s()).isEqualTo(item.shipmentRef());
    }

    @Test
    void getOfAnUnknownShipmentIsEmpty() {
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().build());

        assertThat(repository.get("unknown")).isEmpty();
    }

    @Test
    void manifestExistsQueriesTheManifestIndex() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().count(1).build());

        assertThat(repository.manifestExists(item.manifestNo())).isTrue();

        ArgumentCaptor<QueryRequest> request = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).query(request.capture());
        assertThat(request.getValue().indexName()).isEqualTo("manifest-index");
        assertThat(request.getValue().expressionAttributeValues().get(":m").s()).isEqualTo(item.manifestNo());
        verify(dynamo, never()).scan(any(ScanRequest.class));
    }

    @Test
    void listByCarrierFollowsEveryPageOfTheCarrierIndex() {
        ShipmentItem older = shipment("a-older", "2026-11-18");
        ShipmentItem newer = shipment("b-newer", "2026-11-20");
        Map<String, AttributeValue> olderAttributes = storedAttributes(older);
        Map<String, AttributeValue> newerAttributes = storedAttributes(newer);

        QueryResponse firstPage = QueryResponse.builder()
                .items(List.of(olderAttributes))
                .lastEvaluatedKey(Map.of("shipmentRef", AttributeValue.fromS(older.shipmentRef())))
                .build();
        QueryResponse lastPage = QueryResponse.builder().items(List.of(newerAttributes)).build();
        when(dynamo.queryPaginator(any(QueryRequest.class)))
                .thenAnswer(invocation -> new QueryIterable(dynamo, invocation.getArgument(0)));
        when(dynamo.query(any(QueryRequest.class))).thenReturn(firstPage, lastPage);

        List<ShipmentItem> shipments = repository.listByCarrier(CARRIER_ID);

        assertThat(shipments).containsExactly(older, newer);
        ArgumentCaptor<QueryRequest> request = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).queryPaginator(request.capture());
        assertThat(request.getValue().indexName()).isEqualTo("carrier-dispatch-index");
        assertThat(request.getValue().scanIndexForward()).isTrue();
        assertThat(request.getValue().expressionAttributeValues().get(":c").s()).isEqualTo(CARRIER_ID);
        verify(dynamo, never()).scan(any(ScanRequest.class));
    }

    @Test
    void removeDeletesTheItemByItsKey() {
        repository.remove(item.shipmentRef());

        ArgumentCaptor<DeleteItemRequest> request = ArgumentCaptor.forClass(DeleteItemRequest.class);
        verify(dynamo).deleteItem(request.capture());
        assertThat(request.getValue().tableName()).isEqualTo(TABLE);
        assertThat(request.getValue().key().get("shipmentRef").s()).isEqualTo(item.shipmentRef());
    }

    @Test
    void getUsesTheConfiguredTableAndOnlyThePartitionKey() {
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().build());

        repository.get(item.shipmentRef());

        ArgumentCaptor<GetItemRequest> request = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(dynamo).getItem(request.capture());
        assertThat(request.getValue().tableName()).isEqualTo(TABLE);
        assertThat(request.getValue().key()).containsOnlyKeys("shipmentRef");
    }

    @Test
    void manifestExistsIsFalseWhenTheIndexHasNoMatch() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().count(0).build());

        assertThat(repository.manifestExists("0a1b2c3d-0000-4a6b-8c7d-000000000099")).isFalse();
    }

    @Test
    void manifestExistsAsksTheTableForAtMostOneItem() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().count(1).build());

        repository.manifestExists(item.manifestNo());

        ArgumentCaptor<QueryRequest> request = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).query(request.capture());
        assertThat(request.getValue().tableName()).isEqualTo(TABLE);
        assertThat(request.getValue().keyConditionExpression()).isEqualTo("manifestNo = :m");
        assertThat(request.getValue().limit()).isEqualTo(1);
    }

    @Test
    void listByCarrierOfACarrierWithoutShipmentsIsEmpty() {
        when(dynamo.queryPaginator(any(QueryRequest.class)))
                .thenAnswer(invocation -> new QueryIterable(dynamo, invocation.getArgument(0)));
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().items(List.of()).build());

        assertThat(repository.listByCarrier(CARRIER_ID)).isEmpty();

        ArgumentCaptor<QueryRequest> request = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).queryPaginator(request.capture());
        assertThat(request.getValue().tableName()).isEqualTo(TABLE);
        assertThat(request.getValue().keyConditionExpression()).isEqualTo("carrierId = :c");
    }

    @Test
    void totalChargeKeepsItsTrailingZeroThroughPutAndGet() {
        // 16.90 must be written as the number 16.90, not 16.9 or 1.69E+1
        ShipmentItem roundTotal = new ShipmentItem(item.shipmentRef(), item.manifestNo(), CARRIER_ID, item.dispatchDate(),
                item.registeredAt(), ShipmentState.REGISTERED, 1, new BigDecimal("16.90"), item.manifestKey());
        Map<String, AttributeValue> attributes = storedAttributes(roundTotal);
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().item(attributes).build());

        assertThat(attributes.get("totalCharge").n()).isEqualTo("16.90");
        assertThat(repository.get(item.shipmentRef()).orElseThrow().totalCharge()).isEqualTo(new BigDecimal("16.90"));
    }

    @Test
    void zeroTotalAndLargeTotalAreWrittenAsPlainNumbers() {
        ShipmentItem unrated = new ShipmentItem("a-zero", item.manifestNo(), CARRIER_ID, item.dispatchDate(),
                item.registeredAt(), ShipmentState.REGISTERED, 3, new BigDecimal("0.00"), item.manifestKey());
        ShipmentItem large = new ShipmentItem("b-large", item.manifestNo(), CARRIER_ID, item.dispatchDate(),
                item.registeredAt(), ShipmentState.REGISTERED, 3, new BigDecimal("1E+7").setScale(2), item.manifestKey());

        assertThat(storedAttributes(unrated).get("totalCharge").n()).isEqualTo("0.00");
        assertThat(storedAttributes(large).get("totalCharge").n()).isEqualTo("10000000.00");
    }

    @Test
    void failuresOfTheClientAreNotSwallowed() {
        // the service relies on put throwing so it can remove the archived manifest (§4.0 step 6)
        when(dynamo.putItem(any(PutItemRequest.class)))
                .thenThrow(DynamoDbException.builder().message("ProvisionedThroughputExceeded").build());

        assertThatThrownBy(() -> repository.put(item)).isInstanceOf(DynamoDbException.class);
    }
}
