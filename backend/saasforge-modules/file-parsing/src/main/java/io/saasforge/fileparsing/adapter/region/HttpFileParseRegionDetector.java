package io.saasforge.fileparsing.adapter.region;

import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** Standard scoped detector transport. No request-controlled endpoints, headers, URLs or credentials. */
public final class HttpFileParseRegionDetector implements FileParseRegionDetector {
    public static final String DETECTOR_CODE = "service.http";
    private final Map<Key, HttpRegionService> registrations;
    private final ObjectMapper mapper;
    private final ObjectMapper strictResponseMapper = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final FileParseArtifactPort artifacts;

    public HttpFileParseRegionDetector(List<HttpRegionService> services, ObjectMapper mapper, FileParseArtifactPort artifacts) {
        var indexed = new HashMap<Key, HttpRegionService>();
        for (var service : List.copyOf(services)) {
            if (indexed.putIfAbsent(new Key(service.appId(), service.code(), service.version()), service) != null) {
                throw new IllegalArgumentException("duplicate scoped region service registration");
            }
        }
        this.registrations = Map.copyOf(indexed);
        this.mapper = Objects.requireNonNull(mapper);
        this.artifacts = Objects.requireNonNull(artifacts);
    }
    @Override public String detectorCode() { return DETECTOR_CODE; }

    @Override public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
        var options = command.options();
        RegionDetectorOptions.keys(options, "serviceCode", "serviceVersion");
        if (!(options.get("serviceCode") instanceof String code) || !(options.get("serviceVersion") instanceof String version)) {
            throw new IllegalArgumentException("HTTP region detection requires explicit service code and version");
        }
        var service = registrations.get(new Key(command.context().sourceAppId(), code, version));
        if (service == null) throw new IllegalArgumentException("region service is not registered in current App");
        command.context().requireWorkspaceWriter();
        byte[] requestBytes = request(command, service.maximumRequestBytes());
        HttpResponse<byte[]> response;
        var receivedStatus = new AtomicInteger();
        var boundedBody = BoundedHttpResponseBodies.bytes(service.maximumResponseBytes());
        try (var client = HttpClient.newBuilder().connectTimeout(service.connectTimeout()).followRedirects(HttpClient.Redirect.NEVER).build()) {
            var request = HttpRequest.newBuilder(service.endpoint()).timeout(service.requestTimeout()).header("Content-Type", "application/json")
                    .header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(requestBytes));
            if (service.bearerToken() != null) request.header("Authorization", "Bearer " + service.bearerToken());
            var exchange = client.sendAsync(request.build(), info -> {
                receivedStatus.set(info.statusCode());
                return boundedBody.apply(info);
            });
            try {
                response = exchange.get(service.requestTimeout().toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException | ExecutionException | TimeoutException failure) {
                exchange.cancel(true);
                client.shutdownNow();
                throw failure;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new FileParseStageExecutionException("FILE_PARSE_REGION_SERVICE_UNAVAILABLE", true);
        } catch (ExecutionException | TimeoutException | RuntimeException failure) {
            // The transport may embed endpoint/authentication data in its cause. Do not propagate it.
            if (receivedStatus.get() == 401 || receivedStatus.get() == 403) {
                throw new FileParseStageExecutionException("FILE_PARSE_REGION_SERVICE_AUTHORIZATION_FAILED", false);
            }
            throw new FileParseStageExecutionException("FILE_PARSE_REGION_SERVICE_UNAVAILABLE", true);
        }
        int status = response.statusCode();
        if (status == 401 || status == 403) throw new FileParseStageExecutionException("FILE_PARSE_REGION_SERVICE_AUTHORIZATION_FAILED", false);
        if (status != 200) throw new FileParseStageExecutionException("FILE_PARSE_REGION_SERVICE_STATUS_REJECTED", status == 429 || status >= 500);
        if (!response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            throw protocol();
        }
        JsonNode nativeResponse;
        List<FileParseRegion> regions;
        try {
            nativeResponse = strictResponseMapper.readTree(response.body());
            regions = parse(nativeResponse, command);
        } catch (RuntimeException invalid) { throw protocol(); }
        RegionDetectionEvidence.store(command, DETECTOR_CODE, Map.of("serviceCode", service.code(), "serviceVersion", service.version(),
                "configurationDigest", CanonicalJson.sha256Hex(mapper.valueToTree(options)), "nativeResponse", nativeResponse,
                "regions", regions), mapper, artifacts);
        return regions;
    }

    private byte[] request(FileParseRegionDetectionCommand command, int budget) {
        try {
            var output = new ByteArrayOutputStream() {
                @Override public synchronized void write(byte[] bytes, int offset, int length) {
                    if ((long) count + length > budget) throw new IllegalArgumentException("region request byte budget exceeded");
                    super.write(bytes, offset, length);
                }
                @Override public synchronized void write(int value) {
                    if (count >= budget) throw new IllegalArgumentException("region request byte budget exceeded");
                    super.write(value);
                }
            };
            if (!ImageIO.write(command.sourceImage(), "png", output)) throw new IllegalArgumentException("region image encoder unavailable");
            byte[] body = mapper.writeValueAsBytes(Map.of("version", 1, "coordinateSpace", "INPUT_IMAGE", "width", command.sourceArtifact().width(),
                    "height", command.sourceArtifact().height(), "sourceArtifactId", command.sourceArtifact().artifactId().toString(),
                    "requestReference", command.context().requestId() + ":" + command.sourceArtifact().artifactId(),
                    "contentType", "image/png", "imageBase64", Base64.getEncoder().encodeToString(output.toByteArray())));
            if (body.length > budget) throw new IllegalArgumentException("region request byte budget exceeded");
            return body;
        } catch (IOException encoding) { throw new IllegalArgumentException("region image encoding failed"); }
    }

    private static List<FileParseRegion> parse(JsonNode response, FileParseRegionDetectionCommand command) {
        requireKeys(response, Set.of("version", "coordinateSpace", "width", "height", "regions"), Set.of());
        if (!response.path("version").isIntegralNumber() || response.path("version").intValue() != 1
                || !"INPUT_IMAGE".equals(response.path("coordinateSpace").asString())
                || !sameDimension(response.path("width"), command.sourceArtifact().width())
                || !sameDimension(response.path("height"), command.sourceArtifact().height())
                || !response.path("regions").isArray() || response.path("regions").size() > FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) {
            throw protocol();
        }
        List<FileParseRegion> result = new ArrayList<>();
        var codes = new HashSet<String>();
        var pixels = new HashSet<>();
        for (JsonNode region : response.path("regions")) {
            requireKeys(region, Set.of("code", "x", "y", "width", "height"), Set.of("confidence"));
            if (!region.path("code").isString()) throw protocol();
            double x = finite(region.path("x")), y = finite(region.path("y"));
            double width = finite(region.path("width")), height = finite(region.path("height"));
            int sourceWidth = command.sourceArtifact().width(), sourceHeight = command.sourceArtifact().height();
            if (x < 0 || y < 0 || width <= 0 || height <= 0 || x + width > sourceWidth || y + height > sourceHeight) throw protocol();
            var proposal = new FileParseRegion(region.path("code").asString(),
                    RegionDetectorOptions.pixels(x, y, width, height, sourceWidth, sourceHeight));
            if (!codes.add(proposal.regionCode()) || !pixels.add(proposal.rectangle().toPixels(sourceWidth, sourceHeight))) throw protocol();
            if (region.has("confidence")) {
                double confidence = finite(region.path("confidence"));
                if (confidence < 0 || confidence > 1) throw protocol();
            }
            result.add(proposal);
        }
        return List.copyOf(result);
    }

    private static boolean sameDimension(JsonNode node, int dimension) {
        return node.isIntegralNumber() && node.bigIntegerValue().equals(java.math.BigInteger.valueOf(dimension));
    }
    private static double finite(JsonNode node) {
        if (!node.isNumber() || !Double.isFinite(node.doubleValue())) throw protocol();
        return node.doubleValue();
    }
    private static void requireKeys(JsonNode node, Set<String> required, Set<String> optional) {
        if (!node.isObject()) throw protocol();
        Set<String> keys = new HashSet<>(node.propertyNames());
        if (!keys.containsAll(required)) throw protocol();
        keys.removeAll(required); keys.removeAll(optional);
        if (!keys.isEmpty()) throw protocol();
    }
    private static FileParseStageExecutionException protocol() { return new FileParseStageExecutionException("FILE_PARSE_REGION_SERVICE_PROTOCOL_INVALID", false); }
    private record Key(Long appId, String code, String version) { }

}
