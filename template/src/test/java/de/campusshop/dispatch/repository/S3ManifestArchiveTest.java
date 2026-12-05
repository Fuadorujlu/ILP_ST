package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link S3ManifestArchive} against a mocked {@link S3Client}.
 */
@ExtendWith(MockitoExtension.class)
class S3ManifestArchiveTest {

    private static final String BUCKET = "campusshop-dispatch-manifests";
    private static final String KEY = "manifests/9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b/1f2e3d4c-5b6a-4789-8abc-def012345678.json";
    private static final byte[] RAW = "{\"carrierInternalNotes\":\"kept\"}".getBytes(StandardCharsets.UTF_8);

    @Mock
    private S3Client s3;

    private S3ManifestArchive archive;

    @BeforeEach
    void setUp() {
        DispatchProperties properties = new DispatchProperties(
                new DispatchProperties.Archive(BUCKET),
                new DispatchProperties.Shipments("campusshop-shipments"),
                null
        );
        archive = new S3ManifestArchive(s3, properties);
    }

    @Test
    void archiveStoresTheExactBytesAsJson() throws Exception {
        archive.archive(KEY, RAW);

        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        verify(s3).putObject(request.capture(), body.capture());
        assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(request.getValue().key()).isEqualTo(KEY);
        assertThat(request.getValue().contentType()).isEqualTo("application/json");
        assertThat(body.getValue().contentStreamProvider().newStream().readAllBytes()).isEqualTo(RAW);
    }

    @Test
    void fetchReturnsTheStoredBytes() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), RAW));

        assertThat(archive.fetch(KEY)).contains(RAW);
    }

    @Test
    void fetchOfAMissingKeyIsEmpty() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().build());

        assertThat(archive.fetch(KEY)).isEmpty();
    }

    @Test
    void removeDeletesTheObject() {
        archive.remove(KEY);

        ArgumentCaptor<DeleteObjectRequest> request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(request.getValue().key()).isEqualTo(KEY);
    }

    @Test
    void fetchReadsTheKeyFromTheConfiguredBucket() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), RAW));

        archive.fetch(KEY);

        ArgumentCaptor<GetObjectRequest> request = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(s3).getObjectAsBytes(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(request.getValue().key()).isEqualTo(KEY);
    }

    @Test
    void otherS3FailuresOnFetchAreNotTurnedIntoNotFound() {
        // only NoSuchKey means "no manifest"; access denied or S3 down must surface as an error (500)
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(503).message("Slow Down").build());

        assertThatThrownBy(() -> archive.fetch(KEY)).isInstanceOf(S3Exception.class);
    }

    @Test
    void archiveKeepsNonAsciiBytesUnchanged() throws Exception {
        byte[] raw = "{\"name\":\"Kurier Müller – Ålesund ✓\"}".getBytes(StandardCharsets.UTF_8);

        archive.archive(KEY, raw);

        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        verify(s3).putObject(any(PutObjectRequest.class), body.capture());
        assertThat(body.getValue().contentStreamProvider().newStream().readAllBytes()).isEqualTo(raw);
        assertThat(body.getValue().optionalContentLength()).contains((long) raw.length);
    }

    @Test
    void failedPutIsNotSwallowed() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(S3Exception.builder().statusCode(500).build());

        assertThatThrownBy(() -> archive.archive(KEY, RAW)).isInstanceOf(S3Exception.class);
    }
}
