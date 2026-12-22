package io.saasforge.ocr.adapter.provider;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.file.adapter.http.HttpFileContentDownloader;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider;
import io.saasforge.ocr.adapter.provider.local.LocalOcrProvider;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrNativeProviderBinding;
import io.saasforge.ocr.port.OcrProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class OcrNativeProviderBindingTest {
    private final HttpClient client=mock(HttpClient.class);
    private final HttpFileContentDownloader downloader=mock(HttpFileContentDownloader.class);
    private HuaweiOcrProvider huawei(String endpoint,String secret) {
        return new HuaweiOcrProvider(client,JsonContractSupport.strictMapper(),URI.create(endpoint),"synthetic-project","synthetic-access",secret,null,
                HuaweiOcrProvider.TextOperation.GENERAL_TEXT,false,true,Duration.ofSeconds(30),Clock.fixed(Instant.EPOCH,ZoneOffset.UTC));
    }
    @Test void actualHuaweiConfigurationAndSigningImplementationAreFrozenWithoutCredentialDisclosureOrIo() {
        var first=huawei("https://ocr.test/v1","synthetic-secret-a").nativeBinding().orElseThrow();
        assertThat(first.schemaVersion()).isEqualTo(OcrNativeProviderBinding.VERSION);assertThat(first.providerCode()).isEqualTo("huawei");
        assertThat(first.implementationDependencies()).containsKeys("provider","http-transport","request-signing");
        assertThat(first.implementationDependencies().get("provider")).isEqualTo(HuaweiOcrProvider.class);
        assertThat(first.configurationDigest()).matches("[a-f0-9]{64}");
        assertThat(first).isEqualTo(huawei("https://ocr.test/v1","synthetic-secret-a").nativeBinding().orElseThrow());
        assertThat(first.configurationDigest()).isNotEqualTo(huawei("https://ocr.test/v1","synthetic-secret-b").nativeBinding().orElseThrow().configurationDigest());
        assertThat(first.configurationDigest()).isNotEqualTo(huawei("https://ocr.test/v2","synthetic-secret-a").nativeBinding().orElseThrow().configurationDigest());
        assertThat(first.toString()).doesNotContain("synthetic-secret","synthetic-access","synthetic-project","https://ocr.test");verifyNoInteractions(client);
    }
    @Test void localBindingTracksActualProtocolCredentialsAndSourceDownloadImplementation() {
        var first=new LocalOcrProvider(client,JsonContractSupport.strictMapper(),URI.create("http://ocr.test"),"synthetic-token",LocalOcrProvider.Protocol.MULTIPART,Duration.ofSeconds(30),downloader).nativeBinding().orElseThrow();
        var changed=new LocalOcrProvider(client,JsonContractSupport.strictMapper(),URI.create("http://ocr.test"),"synthetic-token",LocalOcrProvider.Protocol.BASE64_FORM,Duration.ofSeconds(30),downloader).nativeBinding().orElseThrow();
        assertThat(first.providerCode()).isEqualTo("local");assertThat(first.implementationDependencies()).containsKeys("provider","http-transport","source-download");
        assertThat(first.configurationDigest()).isNotEqualTo(changed.configurationDigest());assertThat(first.toString()).doesNotContain("synthetic-token","http://ocr.test");verifyNoInteractions(client,downloader);
    }
    @Test void customProvidersDefaultToUnqualifiedAndInvalidFingerprintsCannotBecomeMetadata() {
        OcrProvider custom=new OcrProvider() {
            public String providerCode() {return "custom";}
            public OcrProviderResult recognize(OcrProviderRequest request) {throw new AssertionError("no invocation");}
        };
        assertThat(custom.nativeBinding()).isEmpty();
        assertThatThrownBy(()->new OcrNativeProviderBinding(OcrNativeProviderBinding.VERSION,"custom","plaintext-secret",Map.of("provider",getClass()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->new OcrNativeProviderBinding(OcrNativeProviderBinding.VERSION,"custom","a".repeat(64),Map.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
