package io.saasforge.ocr.adapter.provider.tencent;

import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import com.tencentcloudapi.ocr.v20181119.models.Coord;
import com.tencentcloudapi.ocr.v20181119.models.GeneralAccurateOCRRequest;
import com.tencentcloudapi.ocr.v20181119.models.IDCardOCRRequest;
import com.tencentcloudapi.ocr.v20181119.models.MLIDPassportOCRRequest;
import com.tencentcloudapi.ocr.v20181119.models.RecognizeTableOCRRequest;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.OcrDocumentFields;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.adapter.provider.OcrNativeSdkCall;
import io.saasforge.ocr.adapter.provider.OcrProviderFailures;
import io.saasforge.ocr.adapter.provider.OcrTableAssembler;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrLayout.Frame;
import io.saasforge.ocr.domain.OcrLayout.Region;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTable;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrLegacyDispatchGate;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import io.saasforge.ocr.port.OcrProvider;
import okhttp3.OkHttpClient;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class TencentOcrProvider implements OcrProvider {
    private final OcrClient client;
    private final OcrNativeSdkCall managed;
    private final OcrLegacyDispatchGate legacyDispatch;
    private final Target target;
    private final OkHttpClient transport;

    public TencentOcrProvider(OcrClient client) {
        this(client, OcrLegacyDispatchGate.unrestricted());
    }

    public TencentOcrProvider(OcrClient client, OcrLegacyDispatchGate legacyDispatch) {
        this.legacyDispatch = Objects.requireNonNull(legacyDispatch);
        this.client = Objects.requireNonNull(client, "client");
        this.managed = null;
        this.target = null;
        this.transport = null;
    }

    public TencentOcrProvider(Target target, Duration timeout, Clock clock, OcrNativeCredentials credentials, OkHttpClient transport) {
        if (target.vendor() != CloudVendor.TENCENT) throw new IllegalArgumentException("Tencent OCR requires a Tencent target");
        this.legacyDispatch = null;
        this.client = null;
        this.target = target;
        this.transport = Objects.requireNonNull(transport);
        this.managed = new OcrNativeSdkCall(target, timeout, clock, credentials);
    }

    @Override
    public String providerCode() { return "tencent"; }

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
        if (managed != null) return managed.execute(request, dispatch -> recognize(sdkClient(dispatch), request));
        try (var lease = legacyDispatch.acquire(CloudVendor.TENCENT)) {
            return recognize(client, request);
        }
    }

    private OcrClient sdkClient(OcrNativeSdkCall.Dispatch dispatch) {
        var http = new HttpProfile();
        http.setEndpoint(target.authority());
        http.setProtocol(HttpProfile.REQ_HTTPS);
        http.setHttpClient(dispatch.transport(transport));
        var profile = new ClientProfile();
        profile.setHttpProfile(http);
        var key = dispatch.key();
        var credential = key.sessionToken() == null ? new Credential(key.accessKeyId(), key.secretAccessKey())
                : new Credential(key.accessKeyId(), key.secretAccessKey(), key.sessionToken());
        return new OcrClient(credential, target.region(), profile);
    }

    private OcrProviderResult recognize(OcrClient client, OcrProviderRequest request) {
        try {
            return switch (request.recognitionType()) {
                case ID_CARD -> identityCard(client, request);
                case PASSPORT -> passport(client, request);
                case TABLE -> table(client, request);
                case GENERAL_TEXT, ADDRESS_PROOF -> text(client, request);
            };
        } catch (ProviderException exception) {
            throw exception;
        } catch (Exception exception) {
            throw OcrProviderFailures.tencent(exception);
        }
    }

    private OcrProviderResult identityCard(OcrClient client, OcrProviderRequest request) throws Exception {
        IDCardOCRRequest providerRequest = new IDCardOCRRequest();
        providerRequest.setImageUrl(request.fileUrl().toString());
        var response = client.IDCardOCR(providerRequest);
        OcrLayoutBuilder layout = layout(request, null);
        List<OcrField> fields = new ArrayList<>();
        field(fields, layout, "name", response.getName(), "Name");
        field(fields, layout, "idNumber", response.getIdNum(), "IdNum");
        field(fields, layout, "sex", response.getSex(), "Sex");
        field(fields, layout, "ethnicity", response.getNation(), "Nation");
        field(fields, layout, "dateOfBirth", response.getBirth(), "Birth");
        field(fields, layout, "address", response.getAddress(), "Address");
        field(fields, layout, "issuingAuthority", response.getAuthority(), "Authority");
        field(fields, layout, "validDate", response.getValidDate(), "ValidDate");
        return result(request, response.getRequestId(), fields, List.of(), List.of(), List.of(), layout).withNativeEvidence(nativeEvidence(response, "IDCardOCR", request));
    }

    private OcrProviderResult passport(OcrClient client, OcrProviderRequest request) throws Exception {
        MLIDPassportOCRRequest providerRequest = new MLIDPassportOCRRequest();
        providerRequest.setImageUrl(request.fileUrl().toString());
        var response = client.MLIDPassportOCR(providerRequest);
        OcrLayoutBuilder layout = layout(request, null);
        List<OcrField> fields = new ArrayList<>();
        field(fields, layout, "passportNumber", response.getID(), "ID");
        field(fields, layout, "name", response.getName(), "Name");
        field(fields, layout, "surname", response.getSurname(), "Surname");
        field(fields, layout, "givenName", response.getGivenName(), "GivenName");
        field(fields, layout, "sex", response.getSex(), "Sex");
        field(fields, layout, "dateOfBirth", response.getDateOfBirth(), "DateOfBirth");
        field(fields, layout, "dateOfExpiration", response.getDateOfExpiration(), "DateOfExpiration");
        field(fields, layout, "issuingCountry", response.getIssuingCountry(), "IssuingCountry");
        field(fields, layout, "nationality", response.getNationality(), "Nationality");
        field(fields, layout, "documentType", response.getType(), "Type");
        List<String> warnings = new ArrayList<>();
        if (response.getWarn() != null) {
            for (Long warning : response.getWarn()) { warnings.add("tencent:" + warning); }
        }
        return result(request, response.getRequestId(), fields, List.of(), List.of(), warnings, layout).withNativeEvidence(nativeEvidence(response, "MLIDPassportOCR", request));
    }

    private OcrProviderResult text(OcrClient client, OcrProviderRequest request) throws Exception {
        GeneralAccurateOCRRequest providerRequest = new GeneralAccurateOCRRequest();
        providerRequest.setImageUrl(request.fileUrl().toString());
        var response = client.GeneralAccurateOCR(providerRequest);
        OcrLayoutBuilder layout = layout(request, response.getAngle());
        List<OcrTextBlock> blocks = new ArrayList<>();
        if (response.getTextDetections() != null) {
            for (int index = 0; index < response.getTextDetections().length; index++) {
                var detection = response.getTextDetections()[index];
                if (detection.getDetectedText() != null && !detection.getDetectedText().isBlank()) {
                    blocks.add(new OcrTextBlock(detection.getDetectedText(),
                            detection.getConfidence() == null ? null : detection.getConfidence().doubleValue()));
                    Region region = polygon(layout, detection.getPolygon());
                    if (region == null && detection.getItemPolygon() != null) {
                        var rect = detection.getItemPolygon();
                        region = layout.region(OcrGeometry.rectangle(rect.getX(), rect.getY(), rect.getWidth(), rect.getHeight()),
                                Frame.DESKEWED_IMAGE);
                    }
                    layout.block(BlockKind.TEXT, detection.getDetectedText(), detection.getConfidence(), region,
                            "/Response/TextDetections/" + index);
                }
            }
        }
        return result(request, response.getRequestId(), List.of(), blocks, List.of(), List.of(), layout).withNativeEvidence(nativeEvidence(response, "GeneralAccurateOCR", request));
    }

    private OcrProviderResult table(OcrClient client, OcrProviderRequest request) throws Exception {
        RecognizeTableOCRRequest providerRequest = new RecognizeTableOCRRequest();
        providerRequest.setImageUrl(request.fileUrl().toString());
        var response = client.RecognizeTableOCR(providerRequest);
        OcrLayoutBuilder layout = layout(request, response.getAngle());
        List<OcrTable> tables = new ArrayList<>();
        if (response.getTableDetections() != null) {
            for (int tableIndex = 0; tableIndex < response.getTableDetections().length; tableIndex++) {
                var table = response.getTableDetections()[tableIndex];
                String path = "/Response/TableDetections/" + tableIndex;
                List<OcrLayout.Cell> evidence = new ArrayList<>();
                List<OcrTableAssembler.Cell> cells = new ArrayList<>();
                if (table.getCells() != null) {
                    for (int cellIndex = 0; cellIndex < table.getCells().length; cellIndex++) {
                        var cell = table.getCells()[cellIndex];
                        cells.add(new OcrTableAssembler.Cell(index(cell.getRowTl()), index(cell.getColTl()),
                                index(cell.getRowBr()), index(cell.getColBr()), cell.getText()));
                        evidence.add(layout.cell(index(cell.getRowTl()), index(cell.getColTl()),
                                index(cell.getRowBr()) - index(cell.getRowTl()), index(cell.getColBr()) - index(cell.getColTl()),
                                cell.getText(), cell.getConfidence(), polygon(layout, cell.getPolygon()),
                                path + "/Cells/" + cellIndex, List.of()));
                    }
                }
                if (!cells.isEmpty()) {
                    OcrTable assembled = OcrTableAssembler.assemble(cells, 0, 0);
                    tables.add(assembled);
                    layout.table(assembled.rows().size(), assembled.rows().getFirst().size(), evidence,
                            polygon(layout, table.getTableCoordPoint()), path);
                }
            }
        }
        return result(request, response.getRequestId(), List.of(), List.of(), tables, List.of(), layout).withNativeEvidence(nativeEvidence(response, "RecognizeTableOCR", request));
    }

    private static io.saasforge.ocr.domain.OcrNativeEvidence nativeEvidence(
            com.tencentcloudapi.common.AbstractModel response, String operation, OcrProviderRequest request) {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var envelope = mapper.createObjectNode();
        envelope.set("Response", mapper.readTree(com.tencentcloudapi.common.AbstractModel.toJsonString(response)));
        return io.saasforge.ocr.domain.OcrNativeEvidence.capture("tencent", "1", operation, envelope,
                request.fileUrl().toASCIIString());
    }

    private static int index(Long value) {
        if (value == null || value < 0 || value > Integer.MAX_VALUE) { throw OcrTableAssembler.invalidTable(); }
        return value.intValue();
    }

    private static void field(List<OcrField> fields, OcrLayoutBuilder layout, String key, String value, String nativeKey) {
        if (value != null && !value.isBlank()) {
            fields.add(new OcrField(key, value, null));
            layout.field(key, value, null, null, "/Response/" + nativeKey);
        }
    }

    private static OcrLayoutBuilder layout(OcrProviderRequest request, Number rotation) {
        return new OcrLayoutBuilder("tencent", request.imageWidth(), request.imageHeight(), rotation);
    }

    private static Region polygon(OcrLayoutBuilder layout, Coord[] values) {
        return layout.region(OcrGeometry.points(values == null ? List.of() : java.util.Arrays.asList(values),
                point -> point.getX(), point -> point.getY()));
    }

    private static OcrProviderResult result(OcrProviderRequest request, String requestId, List<OcrField> fields,
            List<OcrTextBlock> blocks, List<OcrTable> tables, List<String> warnings, OcrLayoutBuilder layout) {
        return new OcrProviderResult(requestId, request.recognitionType().name(),
                OcrDocumentFields.normalize(request.recognitionType(), fields), blocks, tables, warnings, layout.build(request.recognitionType()));
    }
}
