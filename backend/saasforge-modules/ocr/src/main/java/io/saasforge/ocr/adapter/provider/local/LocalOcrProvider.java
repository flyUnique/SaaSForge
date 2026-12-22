package io.saasforge.ocr.adapter.provider.local;

import io.saasforge.file.adapter.http.HttpFileContentDownloader;
import io.saasforge.file.application.FileContentTypeSupport;
import io.saasforge.ocr.adapter.provider.OcrHttpTransport;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

/** tr-run native form protocol. custom-http remains the separate unified JSON protocol. */
public final class LocalOcrProvider implements OcrProvider {
    public enum Protocol { BASE64_FORM, MULTIPART }
    private final HttpClient client;
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final String authorization;
    private final Protocol protocol;
    private final Duration timeout;
    private final HttpFileContentDownloader downloader;
    private final io.saasforge.ocr.port.OcrNativeProviderBinding nativeBinding;

    public LocalOcrProvider(HttpClient client, ObjectMapper mapper, URI endpoint, String authorization,
            Protocol protocol, Duration timeout, HttpFileContentDownloader downloader) {
        this.client = client; this.mapper = JsonContractSupport.strictCopy(mapper); this.endpoint = endpoint; this.authorization = authorization;
        this.protocol = protocol; this.timeout = timeout; this.downloader = downloader;
        nativeBinding=new io.saasforge.ocr.port.OcrNativeProviderBinding(io.saasforge.ocr.port.OcrNativeProviderBinding.VERSION,providerCode(),
                io.saasforge.common.crypto.Sha256Digests.framed(endpoint.toASCIIString(),java.util.Objects.toString(authorization,""),protocol.name(),timeout.toString()),
                java.util.Map.of("provider",LocalOcrProvider.class,"http-transport",OcrHttpTransport.class,"source-download",HttpFileContentDownloader.class));
    }
    @Override public String providerCode() { return "local"; }
    @Override public java.util.Optional<io.saasforge.ocr.port.OcrNativeProviderBinding> nativeBinding() {return java.util.Optional.of(nativeBinding);}

    @Override public OcrProviderResult recognize(OcrProviderRequest request) {
        if (request.executionProfile() != null && !providerCode().equals(request.executionProfile().providerCode())) {
            throw new ProviderException("LOCAL_PROFILE_INVALID", "OCR execution profile does not match provider", false);
        }
        var selectedProtocol = request.executionProfile() == null ? protocol
                : Protocol.valueOf(request.executionProfile().options().get("protocol"));
        if (request.recognitionType() != OcrRecognitionType.GENERAL_TEXT && request.recognitionType() != OcrRecognitionType.ADDRESS_PROOF) {
            throw new ProviderException("LOCAL_UNSUPPORTED_TYPE", "Local OCR does not support this recognition type", false);
        }
        HttpFileContentDownloader.Download source;
        try { source = downloader.download(request.fileUrl()); }
        catch (HttpFileContentDownloader.DownloadException failure) {
            throw new ProviderException("LOCAL_SOURCE_DOWNLOAD_FAILED", "Local OCR source download was rejected or failed", failure.retryable());
        } catch (IllegalArgumentException failure) {
            throw new ProviderException("LOCAL_SOURCE_REJECTED", "Local OCR source download was rejected or failed", false);
        }
        byte[] image = source.bytes();
        String type = FileContentTypeSupport.detectContentType(image);
        String declared = FileContentTypeSupport.normalizeDeclared(request.contentType());
        String downloadedType = FileContentTypeSupport.normalizeDeclared(source.contentType());
        if (!Set.of("image/png", "image/jpeg", "image/webp").contains(type)
                || !(downloadedType.equals(FileContentTypeSupport.OCTET_STREAM) || downloadedType.equals(type))
                || !(declared.equals(FileContentTypeSupport.OCTET_STREAM) || declared.equals(type))) {
            throw new ProviderException("LOCAL_SOURCE_TYPE", "Local OCR source must contain an allowed image", false);
        }
        try {
            byte[] body;
            var headers = new LinkedHashMap<String, String>();
            if (selectedProtocol == Protocol.BASE64_FORM) {
                body = ("img=" + URLEncoder.encode(Base64.getEncoder().encodeToString(image), StandardCharsets.UTF_8) + "&compress=0").getBytes(StandardCharsets.UTF_8);
                headers.put("Content-Type", "application/x-www-form-urlencoded");
            } else {
                String boundary = "ocr-" + UUID.randomUUID();
                String extension = type.equals("image/jpeg") ? "jpg" : type.substring(6);
                var output = new ByteArrayOutputStream();
                output.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"compress\"\r\n\r\n0\r\n"
                        + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"input." + extension
                        + "\"\r\nContent-Type: " + type + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                output.write(image);
                output.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                body = output.toByteArray();
                headers.put("Content-Type", "multipart/form-data; boundary=" + boundary);
            }
            if (authorization != null && !authorization.isBlank()) headers.put("Authorization", authorization);
            var response = OcrHttpTransport.post(client, endpoint, body, headers, timeout, "LOCAL");
            var nativeJson = mapper.readTree(response.body());
            return LocalOcrResponseMapper.map(nativeJson, request).withNativeEvidence(
                    io.saasforge.ocr.domain.OcrNativeEvidence.capture(providerCode(), "1", selectedProtocol.name(), nativeJson,
                            request.fileUrl().toASCIIString()));
        } catch (ProviderException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new ProviderException("LOCAL_INVALID_RESPONSE", "Local OCR response is invalid", false);
        }
    }
}
