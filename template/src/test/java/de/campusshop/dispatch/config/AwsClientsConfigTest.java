package de.campusshop.dispatch.config;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;
import java.net.URL;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AwsClientsConfig} builds the SDK clients from configuration only (spec §4.1, Appendix A.2). No
 * request is sent; the built clients are inspected.
 */
class AwsClientsConfigTest {

    private static final String ENDPOINT = "http://localstack:4566";

    private final AwsClientsConfig config = new AwsClientsConfig(new DispatchProperties(
            new DispatchProperties.Archive("campusshop-dispatch-manifests"),
            new DispatchProperties.Shipments("campusshop-shipments"),
            new DispatchProperties.Aws(ENDPOINT, "eu-central-1", "test-key", "test-secret")
    ));

    @Test
    void s3ClientUsesTheConfiguredEndpointRegionAndCredentials() {
        try (S3Client s3 = config.s3Client()) {
            assertThat(s3.serviceClientConfiguration().endpointOverride()).contains(URI.create(ENDPOINT));
            assertThat(s3.serviceClientConfiguration().region()).isEqualTo(Region.EU_CENTRAL_1);
            AwsCredentials credentials = (AwsCredentials) s3.serviceClientConfiguration().credentialsProvider().resolveIdentity().join();
            assertThat(credentials.accessKeyId()).isEqualTo("test-key");
            assertThat(credentials.secretAccessKey()).isEqualTo("test-secret");
        }
    }

    @Test
    void s3ClientAddressesBucketsByPathForLocalStack() {
        try (S3Client s3 = config.s3Client()) {
            URL url = s3.utilities().getUrl(b -> b.bucket("campusshop-dispatch-manifests").key("manifests/a/b.json"));

            assertThat(url.toString()).isEqualTo(ENDPOINT + "/campusshop-dispatch-manifests/manifests/a/b.json");
        }
    }

    @Test
    void dynamoClientUsesTheConfiguredEndpointAndRegion() {
        try (DynamoDbClient dynamo = config.dynamoDbClient()) {
            assertThat(dynamo.serviceClientConfiguration().endpointOverride()).contains(URI.create(ENDPOINT));
            assertThat(dynamo.serviceClientConfiguration().region()).isEqualTo(Region.EU_CENTRAL_1);
        }
    }
}
