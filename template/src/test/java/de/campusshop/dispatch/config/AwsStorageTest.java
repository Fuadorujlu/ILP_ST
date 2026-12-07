package de.campusshop.dispatch.config;

import com.jayway.jsonpath.JsonPath;
import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.controller.ManifestController;
import de.campusshop.dispatch.controller.ProblemReportAdvice;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.repository.DynamoShipmentRepository;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import de.campusshop.dispatch.service.ChargeCalculator;
import de.campusshop.dispatch.service.ManifestReader;
import de.campusshop.dispatch.service.ShipmentRegistrationService;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.ToxiproxyContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Runs the API against S3 and DynamoDB in LocalStack. Toxiproxy sits in front of DynamoDB only, so
 * the network can fail there while S3 stays reachable. Needs Docker.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@AutoConfigureMockMvc
@Testcontainers
@Tag("slow")
@Timeout(60)
class AwsStorageTest {

    private static final int PROXY_PORT = 8666;

    private static final Network network = Network.newNetwork();

    @Container
    private static final LocalStackContainer localstack = new LocalStackContainer(DockerImageName.parse("localstack/localstack:3"))
            .withServices(LocalStackContainer.Service.S3, LocalStackContainer.Service.DYNAMODB)
            .withNetwork(network)
            .withNetworkAliases("localstack");

    @Container
    private static final ToxiproxyContainer toxiproxy = new ToxiproxyContainer(DockerImageName.parse("ghcr.io/shopify/toxiproxy:2.12.0"))
            .withNetwork(network);

    private static Proxy dynamoProxy;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private S3Client s3;
    @Autowired
    private DispatchProperties properties;
    @Autowired
    private ShipmentRepository shipments;
    @Autowired
    private ManifestArchive archive;
    @Autowired
    private TariffClient tariffClient;
    @Autowired
    private ManifestReader reader;
    @Autowired
    private Clock clock;

    private final String carrierId = UUID.randomUUID().toString();
    private final String manifest = """
            { "manifestNo": "%s",
              "carrier": { "carrierId": "%s", "contactEmail": "ops@campus-couriers.example" },
              "dispatchDate": "2026-11-20", "parcels": [ { "tariffCode": "TRF-1", "weightKg": 2.5 } ] }
            """.formatted(UUID.randomUUID(), carrierId);

    @DynamicPropertySource
    static void awsProperties(DynamicPropertyRegistry registry) {
        registry.add("dispatch.aws.endpoint", () -> localstack.getEndpoint().toString());
    }

    /** The same bucket, table and indexes as aws/init.sh. */
    @BeforeAll
    static void setUp(@Autowired S3Client s3, @Autowired DynamoDbClient dynamo, @Autowired DispatchProperties properties) throws IOException {
        s3.createBucket(b -> b.bucket(properties.archive().bucket()));
        dynamo.createTable(t -> t.tableName(properties.shipments().table())
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(Stream.of("shipmentRef", "manifestNo", "carrierId", "dispatchDate")
                        .map(name -> AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build())
                        .toList())
                .keySchema(key("shipmentRef", KeyType.HASH))
                .globalSecondaryIndexes(
                        index("manifest-index", key("manifestNo", KeyType.HASH)),
                        index("carrier-dispatch-index", key("carrierId", KeyType.HASH), key("dispatchDate", KeyType.RANGE))));
        dynamo.waiter().waitUntilTableExists(t -> t.tableName(properties.shipments().table()));

        dynamoProxy = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort())
                .createProxy("dynamodb", "0.0.0.0:" + PROXY_PORT, "localstack:4566");
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }

    private static GlobalSecondaryIndex index(String name, KeySchemaElement... keys) {
        return GlobalSecondaryIndex.builder().indexName(name).keySchema(keys)
                .projection(p -> p.projectionType(ProjectionType.ALL)).build();
    }

    private List<String> archivedKeys() {
        return s3.listObjectsV2(r -> r.bucket(properties.archive().bucket()).prefix("manifests/" + carrierId + "/"))
                .contents().stream().map(S3Object::key).toList();
    }

    /** Registers the manifest with DynamoDB reached through Toxiproxy and S3 reached directly. */
    private ResultActions registerThroughProxy(TariffClient tariffs) throws Exception {
        String proxyUrl = "http://" + toxiproxy.getHost() + ":" + toxiproxy.getMappedPort(PROXY_PORT);
        DispatchProperties.Aws aws = properties.aws();
        DispatchProperties proxied = new DispatchProperties(properties.archive(), properties.shipments(),
                new DispatchProperties.Aws(proxyUrl, aws.region(), aws.accessKey(), aws.secretKey()));

        try (DynamoDbClient dynamo = new AwsClientsConfig(proxied).dynamoDbClient()) {
            ShipmentRegistrationService registration = new ShipmentRegistrationService(new DynamoShipmentRepository(dynamo, proxied),
                    archive, tariffs, new ChargeCalculator(), new ManifestMapper(), clock);
            return MockMvcBuilders.standaloneSetup(new ManifestController(reader, registration))
                    .setControllerAdvice(new ProblemReportAdvice(clock))
                    .build()
                    .perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest));
        }
    }

    @Test
    void registerReadListAndDelete() throws Exception {
        MvcResult result = mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalCharge").value(8.25))
                .andReturn();
        String shipmentRef = JsonPath.read(result.getResponse().getContentAsString(), "$.shipmentRef");
        String manifestKey = "manifests/" + carrierId + "/" + shipmentRef + ".json";

        assertThat(archivedKeys()).containsExactly(manifestKey);
        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.carrierId").value(carrierId))
                .andExpect(jsonPath("$.totalCharge").value(8.25))
                .andExpect(jsonPath("$.manifestKey").value(manifestKey));
        mvc.perform(get("/shipments/{ref}/manifest", shipmentRef))
                .andExpect(status().isOk())
                .andExpect(content().string(manifest));

        // one request through each index
        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].shipmentRef").value(shipmentRef));
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MANIFEST"));

        mvc.perform(delete("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNoContent());

        mvc.perform(get("/shipments/{ref}", shipmentRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
        assertThat(archivedKeys()).isEmpty();
    }

    /** 3 s is below the AWS SDK's 30 s read timeout, so both DynamoDB calls are slow but succeed. */
    @Test
    void slowDynamoDbDelaysTheRegistration() throws Exception {
        dynamoProxy.toxics().latency("latency", ToxicDirection.DOWNSTREAM, 3000);

        try {
            long start = System.nanoTime();
            registerThroughProxy(tariffClient).andExpect(status().isCreated());
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(elapsedMs).isBetween(6000L, 15_000L);
            assertThat(archivedKeys()).hasSize(1);
            assertThat(shipments.listByCarrier(carrierId)).hasSize(1);
        } finally {
            dynamoProxy.toxics().get("latency").remove();
        }
    }

    @Test
    void cutDynamoDbConnectionLeavesNoArchivedManifest() throws Exception {
        List<String> keysBeforeTheCut = new ArrayList<>();
        // pricing runs after the S3 write and before the DynamoDB write
        TariffClient cuttingClient = tariffCode -> {
            keysBeforeTheCut.addAll(archivedKeys());
            try {
                dynamoProxy.disable();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return tariffClient.findTariff(tariffCode);
        };

        try {
            registerThroughProxy(cuttingClient)
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));

            assertThat(keysBeforeTheCut).hasSize(1);
            assertThat(archivedKeys()).isEmpty();
            assertThat(shipments.listByCarrier(carrierId)).isEmpty();
        } finally {
            dynamoProxy.enable();
        }
    }

    @Test
    @Disabled("BUG 7: a lost DynamoDB reply removes the archived manifest but leaves the record")
    void lostDynamoDbReplyKeepsS3AndDynamoDbInSync() throws Exception {
        // requests still reach DynamoDB, only the replies are dropped
        TariffClient losingClient = tariffCode -> {
            try {
                dynamoProxy.toxics().timeout("lost-reply", ToxicDirection.DOWNSTREAM, 500);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return tariffClient.findTariff(tariffCode);
        };

        try {
            registerThroughProxy(losingClient);

            assertThat(archivedKeys()).hasSameSizeAs(shipments.listByCarrier(carrierId));
        } finally {
            dynamoProxy.toxics().get("lost-reply").remove();
        }
    }
}
