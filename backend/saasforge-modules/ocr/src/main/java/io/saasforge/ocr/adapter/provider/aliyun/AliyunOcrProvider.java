package io.saasforge.ocr.adapter.provider.aliyun;

import com.aliyun.auth.credentials.Credential;
import com.aliyun.auth.credentials.provider.StaticCredentialProvider;
import com.aliyun.ocr_api20210707.Client;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextRequest;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody;
import com.aliyun.sdk.service.ocr_api20210707.AsyncClient;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.OcrTableAssembler;
import io.saasforge.ocr.adapter.provider.OcrDocumentFields;
import io.saasforge.ocr.adapter.provider.OcrNativeSdkCall;
import io.saasforge.ocr.adapter.provider.OcrProviderFailures;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTable;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrLegacyDispatchGate;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import io.saasforge.ocr.port.OcrProvider;
import darabonba.core.client.ClientOverrideConfiguration;
import darabonba.core.policy.retry.RetryPolicy;
import okhttp3.OkHttpClient;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public class AliyunOcrProvider implements OcrProvider {
    private final Client client;
    private final OcrNativeSdkCall managed;
    private final OcrLegacyDispatchGate legacyDispatch;
    private final Target target;
    private final OkHttpClient transport;

    public AliyunOcrProvider(Client client) {
        this(client, OcrLegacyDispatchGate.unrestricted());
    }

    public AliyunOcrProvider(Client client, OcrLegacyDispatchGate legacyDispatch) {
        this.legacyDispatch = Objects.requireNonNull(legacyDispatch);
        this.client = Objects.requireNonNull(client, "client");
        this.managed = null;
        this.target = null;
        this.transport = null;
    }

    public AliyunOcrProvider(Target target, Duration timeout, Clock clock, OcrNativeCredentials credentials, OkHttpClient transport) {
        if (target.vendor() != CloudVendor.ALIYUN) throw new IllegalArgumentException("Aliyun OCR requires an Aliyun target");
        this.legacyDispatch = null;
        this.client = null;
        this.target = target;
        this.transport = Objects.requireNonNull(transport);
        this.managed = new OcrNativeSdkCall(target, timeout, clock, credentials);
    }

    @Override
    public String providerCode() { return "aliyun"; }

    @Override
    public boolean requiresManagedCredentialProof() { return managed != null; }

    @Override public void pinAcceptedNativeJob(io.saasforge.ocr.port.OcrNativeCredentials.AcceptedJob job) {
        if (managed != null) managed.pinAcceptedJob(job);
    }

    @Override public java.util.Optional<OcrProviderResult> recoverNative(
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile) {
        return managed == null ? java.util.Optional.empty() : managed.recover(owner, type, profile);
    }

    @Override public void publishAcceptedNativeJob(io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile, Runnable publish) {
        if (managed == null) publish.run();
        else managed.publishAcceptedJob(owner, type, profile, publish);
    }

    @Override public void settleNativeArtifact(io.saasforge.common.http.ProviderHttpCredentials.Attempt owner,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile, Long artifactId) {
        if (managed != null) managed.settleArtifact(owner, type, profile, artifactId);
    }

    @Override
    public OcrProviderResult recognize(OcrProviderRequest request) {
        if (managed != null) return managed.execute(request, dispatch -> recognizeManaged(request, dispatch));
        try (var lease = legacyDispatch.acquire(CloudVendor.ALIYUN)) {
            var response = client.recognizeAllText(new RecognizeAllTextRequest()
                    .setUrl(request.fileUrl().toString()).setType(type(request))
                    .setOutputCoordinate("points").setOutputOricoord(true));
            return map(request, response.getBody());
        } catch (ProviderException exception) {
            throw exception;
        } catch (Exception exception) {
            throw OcrProviderFailures.aliyun(exception);
        }
    }

    private OcrProviderResult recognizeManaged(OcrProviderRequest request, OcrNativeSdkCall.Dispatch dispatch) {
        var key = dispatch.key();
        var sdkKey = Credential.builder().accessKeyId(key.accessKeyId()).accessKeySecret(key.secretAccessKey());
        if (key.sessionToken() != null) sdkKey.securityToken(key.sessionToken());
        var config = ClientOverrideConfiguration.create().setEndpointOverride(target.authority()).setProtocol("HTTPS")
                .setRetryPolicy(RetryPolicy.none());
        try (var transportLease = new AliyunOcrSdkTransport(dispatch.transport(transport));
             var sdk = AsyncClient.builder().region(target.region()).credentialsProvider(StaticCredentialProvider.create(sdkKey.build()))
                     .overrideConfiguration(config).httpClient(transportLease).build()) {
            var input = com.aliyun.sdk.service.ocr_api20210707.models.RecognizeAllTextRequest.builder()
                    .url(request.fileUrl().toString()).type(type(request)).outputCoordinate("points").outputOricoord(true).build();
            var response = sdk.recognizeAllText(input).get(dispatch.remaining().toMillis(), TimeUnit.MILLISECONDS);
            var body = response.getBody();
            return map(request, body == null ? null : RecognizeAllTextResponseBody.build(body.toMap()));
        } catch (ProviderException exception) {
            throw exception;
        } catch (Exception exception) {
            throw OcrProviderFailures.aliyun(exception);
        }
    }

    private OcrProviderResult map(OcrProviderRequest request, RecognizeAllTextResponseBody body) {
        if (body == null || body.getData() == null) {
            throw new ProviderException("OCR_PROVIDER_RESPONSE_INVALID", "provider response contains no data", false, true);
        }
        var data = body.getData();
        List<OcrField> fields = new ArrayList<>();
        List<OcrTextBlock> blocks = new ArrayList<>();
        List<OcrTable> tables = new ArrayList<>();
        if (data.getSubImages() != null) {
            for (var image : data.getSubImages()) {
                if (image.getKvInfo() != null && image.getKvInfo().getKvDetails() != null) {
                    image.getKvInfo().getKvDetails().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                            .forEach(entry -> {
                                var value = entry.getValue();
                                if (value != null && value.getValue() != null && !value.getValue().isBlank()) {
                                    String key = value.getKeyName() == null || value.getKeyName().isBlank()
                                            ? entry.getKey() : value.getKeyName();
                                    fields.add(new OcrField(key, value.getValue(), value.getValueConfidence() == null
                                            ? null : value.getValueConfidence().doubleValue()));
                                }
                            });
                }
                if (image.getBlockInfo() != null && image.getBlockInfo().getBlockDetails() != null) {
                    for (var block : image.getBlockInfo().getBlockDetails()) {
                        if (block.getBlockContent() != null && !block.getBlockContent().isBlank()) {
                            blocks.add(new OcrTextBlock(block.getBlockContent(), block.getBlockConfidence() == null
                                    ? null : block.getBlockConfidence().doubleValue()));
                        }
                    }
                }
                if (image.getTableInfo() != null && image.getTableInfo().getTableDetails() != null) {
                    for (var table : image.getTableInfo().getTableDetails()) {
                        List<OcrTableAssembler.Cell> cells = new ArrayList<>();
                        if (table.getCellDetails() != null) {
                            for (var cell : table.getCellDetails()) {
                                cells.add(new OcrTableAssembler.Cell(index(cell.getRowStart()), index(cell.getColumnStart()),
                                        inclusiveEnd(cell.getRowEnd()), inclusiveEnd(cell.getColumnEnd()), cell.getCellContent()));
                            }
                        }
                        tables.add(OcrTableAssembler.assemble(cells, size(table.getRowCount()), size(table.getColumnCount())));
                    }
                }
            }
        }
        if (blocks.isEmpty() && data.getContent() != null && !data.getContent().isBlank()) {
            blocks.add(new OcrTextBlock(data.getContent(), null));
        }
        return new OcrProviderResult(body.getRequestId(), request.recognitionType().name(),
                OcrDocumentFields.normalize(request.recognitionType(), fields), blocks, tables, List.of(),
                AliyunOcrLayoutMapper.map(data, request)).withNativeEvidence(
                io.saasforge.ocr.domain.OcrNativeEvidence.capture(providerCode(), "1", "RecognizeAllText",
                        new tools.jackson.databind.json.JsonMapper().valueToTree(body.toMap()), request.fileUrl().toASCIIString()));
    }

    private static int index(Integer value) {
        if (value == null || value < 0) { throw OcrTableAssembler.invalidTable(); }
        return value;
    }

    // Aliyun uses inclusive ending indices; our table assembler uses exclusive bounds.
    private static int inclusiveEnd(Integer value) {
        int end = index(value);
        if (end == Integer.MAX_VALUE) throw OcrTableAssembler.invalidTable();
        return end + 1;
    }

    private static int size(Integer value) { return value == null ? 0 : index(value); }

    private static String type(OcrProviderRequest request) {
        return switch (request.recognitionType()) {
            case ID_CARD -> "IdCard";
            case PASSPORT -> "InternationalPassport";
            case TABLE -> "Table";
            case GENERAL_TEXT, ADDRESS_PROOF -> "General";
        };
    }
}
