package io.saasforge.file.adapter.storage.tencent;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.model.CannedAccessControlList;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;
import com.qcloud.cos.region.Region;
import io.saasforge.common.http.UriQueryParameters;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PutObjectRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TencentCosObjectStoragePortTest {

    private static final Instant EXPIRES_AT = Instant.parse("2099-01-01T00:00:00Z");

    @Test
    void directUploadUsesAnExplicitPrivateAclAndPreservesTheOriginalObject() throws Exception {
        COSClient client = mock(COSClient.class);
        byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
        var stream = new ByteArrayInputStream(body);
        String checksum = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

        new TencentCosObjectStoragePort(client, properties()).putObject(new PutObjectRequest(
                "fixture-file", "fixture/object.txt", "text/plain", 5L, checksum, stream));

        var captured = ArgumentCaptor.forClass(com.qcloud.cos.model.PutObjectRequest.class);
        verify(client).putObject(captured.capture());
        var request = captured.getValue();
        assertThat(request.getCannedAcl()).isEqualTo(CannedAccessControlList.Private);
        assertThat(request.getBucketName()).isEqualTo("fixture-bucket-1250000000");
        assertThat(request.getKey()).isEqualTo("fixture/object.txt");
        assertThat(request.getMetadata().getContentType()).isEqualTo("text/plain");
        assertThat(request.getMetadata().getContentLength()).isEqualTo(5L);
        assertThat(request.getMetadata().getUserMetaDataOf("checksum-sha256")).isEqualTo(checksum);
        assertThat(request.getInputStream()).isSameAs(stream);
        assertThat(request.getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test
    void presignedUploadSignsThePrivateAclAndRequiresItAlongsideTheOriginalContentType() throws Exception {
        COSClient client = signingClient();
        var response = new TencentCosObjectStoragePort(client, properties()).createPresignedUpload(upload("text/plain"));

        var captured = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
        verify(client).generatePresignedUrl(captured.capture());
        assertThat(captured.getValue().getMethod()).isEqualTo(HttpMethodName.PUT);
        assertThat(captured.getValue().getBucketName()).isEqualTo("fixture-bucket-1250000000");
        assertThat(captured.getValue().getKey()).isEqualTo("fixture/object.txt");
        assertThat(captured.getValue().getExpiration()).isEqualTo(Date.from(EXPIRES_AT));
        assertThat(captured.getValue().getContentType()).isEqualTo("text/plain");
        assertThat(captured.getValue().getCustomRequestHeaders()).containsEntry("x-cos-acl", "private");
        assertThat(response.headers()).containsOnlyKeys("Content-Type", "x-cos-acl")
                .containsEntry("Content-Type", "text/plain").containsEntry("x-cos-acl", "private");
        assertThat(response.uploadMethod()).isEqualTo("PUT");
        assertThat(response.expiresAt()).isEqualTo(EXPIRES_AT);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void privateAclIsStillRequiredWhenNoContentTypeHeaderIsReturned(String contentType) throws Exception {
        COSClient client = signingClient();
        var response = new TencentCosObjectStoragePort(client, properties()).createPresignedUpload(upload(contentType));

        assertThat(response.headers()).containsOnlyKeys("x-cos-acl").containsEntry("x-cos-acl", "private");
        var captured = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
        verify(client).generatePresignedUrl(captured.capture());
        assertThat(captured.getValue().getCustomRequestHeaders()).containsEntry("x-cos-acl", "private");
    }

    @Test
    void actualOfflineSdkSignatureIncludesPrivateAclAndContentTypeHeaders() {
        ClientConfig config = new ClientConfig(new Region("ap-shanghai"));
        config.setPrintShutdownStackTrace(false);
        // URL signing is local; no request is sent and credentials are synthetic.
        COSClient client = new COSClient(new BasicCOSCredentials("fixture-access", "fixture-secret"), config);
        try {
            var storage = new TencentCosObjectStoragePort(client, properties());
            var upload = storage.createPresignedUpload(upload("text/plain"));
            assertThat(signedHeaders(upload.uploadUrl())).contains("x-cos-acl", "content-type");
            assertThat(upload.headers()).containsEntry("x-cos-acl", "private");

            var download = storage.createPresignedAccess(access(FileAccessAction.DOWNLOAD));
            assertThat(signedHeaders(download.url())).doesNotContain("x-cos-acl");
            assertThat(download.headers()).isEmpty();
        } finally {
            client.shutdown();
        }
    }

    @ParameterizedTest
    @EnumSource(value = FileAccessAction.class, names = {"DOWNLOAD", "PREVIEW"})
    void ordinaryAccessSigningDoesNotAddAnUploadAcl(FileAccessAction action) throws Exception {
        COSClient client = signingClient();
        var response = new TencentCosObjectStoragePort(client, properties()).createPresignedAccess(access(action));

        var captured = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
        verify(client).generatePresignedUrl(captured.capture());
        assertThat(captured.getValue().getMethod()).isEqualTo(HttpMethodName.GET);
        assertThat(captured.getValue().getCustomRequestHeaders()).isNullOrEmpty();
        assertThat(captured.getValue().getExpiration()).isEqualTo(Date.from(EXPIRES_AT));
        assertThat(response.headers()).isEmpty();
        assertThat(response.method()).isEqualTo("GET");
    }

    private static COSClient signingClient() throws Exception {
        COSClient client = mock(COSClient.class);
        when(client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
                .thenReturn(URI.create("https://fixture.invalid/object").toURL());
        return client;
    }

    private static String[] signedHeaders(URI url) {
        String authorization = UriQueryParameters.singleValues(url).get("sign");
        assertThat(authorization).isNotBlank();
        String headerList = UriQueryParameters.singleValues(URI.create("https://fixture.invalid/?" + authorization))
                .get("q-header-list");
        assertThat(headerList).isNotNull();
        return headerList.split(";");
    }

    private static PresignedUploadRequest upload(String contentType) {
        return new PresignedUploadRequest("fixture-file", "fixture/object.txt", contentType, 5L, null, EXPIRES_AT);
    }

    private static PresignedAccessRequest access(FileAccessAction action) {
        return new PresignedAccessRequest("fixture-file", "fixture/object.txt", "object.txt", "text/plain", action, EXPIRES_AT);
    }

    private static FileProperties properties() {
        FileProperties properties = new FileProperties();
        properties.getStorage().setBucket("fixture-bucket-1250000000");
        return properties;
    }
}
