package io.saasforge.sandbox.sessionruntime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchAction;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.BINDING_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.NOW;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.PROFILE_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.REQUEST_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.TEMPLATE_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.context;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxFunctionRuntimeCodecTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final SandboxFunctionRuntimeCodec codec = new SandboxFunctionRuntimeCodec(objectMapper);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = SandboxOperationType.class, names = {"FILE_LIST", "PROCESS_LIST", "SANDBOX_LIST"})
    void decodesEmptyRuntimeListArraysIntoTypedPayloads(SandboxOperationType type) {
        var result = decodeList(type, "[]", 1);

        assertThat(result.itemKind()).isEqualTo(switch (type) {
            case FILE_LIST -> "FILE_ENTRY";
            case PROCESS_LIST -> "PROCESS";
            case SANDBOX_LIST -> "INSTANCE";
            default -> throw new AssertionError(type);
        });
        assertThat(result.items()).isEmpty();
    }

    @Test
    void decodesNonEmptyFileListWireArrayAndPreservesTypedObjectResults() {
        String items = """
                [{"path":"report.txt","directory":false,"sizeBytes":13},
                 {"path":"archive","directory":true,"sizeBytes":0}]
                """;
        for (String payload : new String[]{items, "{\"itemKind\":\"FILE_ENTRY\",\"items\":" + items + "}"}) {
            var result = decodeList(SandboxOperationType.FILE_LIST, payload, 2);
            assertThat(result.itemKind()).isEqualTo("FILE_ENTRY");
            assertThat(result.items()).containsExactly(
                    new SandboxFileEntry(new SandboxWorkspacePath("report.txt"), false, 13),
                    new SandboxFileEntry(new SandboxWorkspacePath("archive"), true, 0));
        }
    }

    @Test
    void decodesNonEmptyProcessListWireArrayAndPreservesTypedObjectResults() {
        String items = """
                [{"processId":"8001","providerProcessId":"proc-8001","status":"EXITED","exitCode":7},
                 {"processId":"8002","providerProcessId":"proc-8002","status":"RUNNING","exitCode":null}]
                """;
        for (String payload : new String[]{items, "{\"itemKind\":\"PROCESS\",\"items\":" + items + "}"}) {
            var result = decodeList(SandboxOperationType.PROCESS_LIST, payload, 2);
            assertThat(result.itemKind()).isEqualTo("PROCESS");
            assertThat(result.items()).containsExactly(
                    new SandboxProviderProcessView(8001L, "proc-8001", "EXITED", 7),
                    new SandboxProviderProcessView(8002L, "proc-8002", "RUNNING", null));
        }
    }

    @Test
    void rejectsListArraysOverTheOriginalRequestLimit() {
        assertThatThrownBy(() -> decodeList(SandboxOperationType.FILE_LIST,
                "[{\"path\":\"a\",\"directory\":false,\"sizeBytes\":0},{\"path\":\"b\",\"directory\":true,\"sizeBytes\":0}]", 1))
                .isInstanceOf(SandboxProtocolException.class).hasMessageContaining("exceeds the requested limit");
        assertThatThrownBy(() -> decodeList(SandboxOperationType.PROCESS_LIST,
                "[{\"processId\":\"8001\",\"providerProcessId\":\"p1\",\"status\":\"RUNNING\"},"
                        + "{\"processId\":\"8002\",\"providerProcessId\":\"p2\",\"status\":\"RUNNING\"}]", 1))
                .isInstanceOf(SandboxProtocolException.class).hasMessageContaining("exceeds the requested limit");
    }

    @Test
    void sandboxListArraysRemainBoundToTheirExactSelectors() {
        String items = """
                [{"logicalSandboxId":"7001","reference":"session-7001",
                  "providerScopeTag":"provider-scope-tag-7001","status":"RUNNING"}]
                """;
        assertThat(decodeList(SandboxOperationType.SANDBOX_LIST, items, 1).items()).singleElement()
                .isInstanceOf(SandboxProviderInstanceView.class);
        assertThatThrownBy(() -> decodeList(SandboxOperationType.SANDBOX_LIST,
                items.replace("provider-scope-tag-7001", "other-scope"), 1))
                .isInstanceOf(SandboxProtocolException.class).hasMessageContaining("different scope tag");
    }

    @Test
    void processListArraysStillRejectDuplicateLogicalProcesses() {
        String item = "{\"processId\":\"8001\",\"providerProcessId\":\"p1\",\"status\":\"RUNNING\"}";
        assertThatThrownBy(() -> decodeList(SandboxOperationType.PROCESS_LIST, "[" + item + "," + item + "]", 2))
                .isInstanceOf(SandboxProtocolException.class).hasMessageContaining("duplicate process");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "[{\"directory\":false,\"sizeBytes\":0}]", "[{\"path\":\"a\",\"sizeBytes\":0}]",
            "[{\"path\":\"a\",\"directory\":false}]", "[null]", "[\"file\"]",
            "{\"itemKind\":\"PROCESS\",\"items\":[]}", "{\"itemKind\":\"FILE_ENTRY\"}",
            "{\"items\":[]}", "{\"itemKind\":\"FILE_ENTRY\",\"items\":{}}", "null", "42"
    })
    void rejectsMalformedFileListsAndWrongTypedItemKinds(String payload) {
        assertThatThrownBy(() -> decodeList(SandboxOperationType.FILE_LIST, payload, 2))
                .isInstanceOf(SandboxProtocolException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "[{\"providerProcessId\":\"p1\",\"status\":\"RUNNING\"}]",
            "[{\"processId\":\"8001\",\"status\":\"RUNNING\"}]",
            "[{\"processId\":\"8001\",\"providerProcessId\":\"p1\"}]",
            "{\"itemKind\":\"FILE_ENTRY\",\"items\":[]}", "[{}]"
    })
    void rejectsMalformedProcessListsAndWrongTypedItemKinds(String payload) {
        assertThatThrownBy(() -> decodeList(SandboxOperationType.PROCESS_LIST, payload, 2))
                .isInstanceOf(SandboxProtocolException.class);
    }

    private SandboxProviderResultPayload.ListResult decodeList(SandboxOperationType type, String payload, int limit) {
        SandboxProviderRequest request = switch (type) {
            case FILE_LIST -> new SandboxFileListRequest(new SandboxProviderInstanceReference("session-7001"),
                    new SandboxWorkspacePath("."), limit);
            case PROCESS_LIST -> new SandboxProcessListRequest(new SandboxProviderInstanceReference("session-7001"), limit);
            case SANDBOX_LIST -> new SandboxProviderListRequest(List.of(new SandboxProviderInstanceSelector(
                    7001L, Optional.of(new SandboxProviderInstanceReference("session-7001")),
                    "provider-scope-tag-7001", Optional.empty())), limit);
            default -> throw new AssertionError(type);
        };
        String response = """
                {"schemaVersion":"sandbox-function-v1","operationId":"9001",\
                "requestId":"sandbox-request-9001","status":"SUCCEEDED",\
                "receipt":{"providerRequestId":"runtime-9001","acceptedAt":"2026-09-11T12:00:01Z"},\
                "result":%s}
                """.formatted(payload);
        var completed = (SandboxProviderOperationResult.Completed) codec.decode(context(type), request,
                new SandboxFunctionRuntimeExchange(200, response.getBytes(StandardCharsets.UTF_8),
                        URI.create("https://runtime.example/operations")));
        return (SandboxProviderResultPayload.ListResult) completed.result();
    }

    @Test
    void attachmentAllowsEmptyBinaryStreamsBeforeOutputArrives() {
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest(
                new SandboxProviderInstanceReference("session-7001"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("proc-8001"));
        byte[] response = ("""
                {"schemaVersion":"sandbox-function-v1","operationId":"9001",
                "requestId":"sandbox-request-9001","status":"SUCCEEDED",
                "receipt":{"providerRequestId":"runtime-9001","acceptedAt":"2026-09-11T12:00:01Z"},
                "result":{"processId":"8001","attached":true,"stdoutBase64":"","stderrBase64":"",
                "nextCursor":"0:0","eof":false,"truncated":false,"gap":false}}
                """).getBytes(StandardCharsets.UTF_8);
        var completed = (SandboxProviderOperationResult.Completed) codec.decode(
                context(SandboxOperationType.PROCESS_ATTACH), request,
                new SandboxFunctionRuntimeExchange(200, response, URI.create("https://runtime.example/operations")));
        var attachment = (SandboxProcessAttachment) completed.result();
        assertThat(attachment.stdout()).isEmpty();
        assertThat(attachment.stderr()).isEmpty();
        assertThat(attachment.nextCursor()).isEqualTo("0:0");
        assertThat(attachment.eof()).isFalse();
    }

    @Test
    void attachmentPreservesBinaryOutputCursorAndCompletion() {
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest(
                new SandboxProviderInstanceReference("session-7001"), 8001L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("proc-8001"));
        byte[] response = ("""
                {"schemaVersion":"sandbox-function-v1","operationId":"9001",
                "requestId":"sandbox-request-9001","status":"SUCCEEDED",
                "receipt":{"providerRequestId":"runtime-9001","acceptedAt":"2026-09-11T12:00:01Z"},
                "result":{"processId":"8001","attached":true,"stdoutBase64":"AP8=","stderrBase64":"ZXJy",
                "nextCursor":"2:3","eof":true,"truncated":false,"gap":false}}
                """).getBytes(StandardCharsets.UTF_8);
        var completed = (SandboxProviderOperationResult.Completed) codec.decode(
                context(SandboxOperationType.PROCESS_ATTACH), request,
                new SandboxFunctionRuntimeExchange(200, response, URI.create("https://runtime.example/operations")));
        var attachment = (SandboxProcessAttachment) completed.result();
        assertThat(attachment.stdout()).containsExactly((byte) 0, (byte) 0xff);
        assertThat(attachment.stderr()).isEqualTo("err".getBytes(StandardCharsets.UTF_8));
        assertThat(attachment.nextCursor()).isEqualTo("2:3");
        assertThat(attachment.eof()).isTrue();
    }

    @Test
    void encodesCanonicalFunctionEnvelopeWithoutLeakingTraceHeaderIntoBody() throws Exception {
        var context = context(SandboxOperationType.SANDBOX_CREATE);
        var request = new SandboxCreateProviderRequest(
                7001L,
                TEMPLATE_DIGEST,
                PROFILE_DIGEST,
                Duration.ofMinutes(30));

        SandboxFunctionRuntimeCall call = codec.encode(context, request);
        JsonNode document = objectMapper.readTree(call.body());

        assertThat(call.operationType()).isEqualTo("SANDBOX_CREATE");
        assertThat(call.canonicalRequestDigest()).isEqualTo(REQUEST_DIGEST);
        assertThat(call.traceParent()).contains(
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(document.get("schemaVersion").asText()).isEqualTo("sandbox-function-v1");
        assertThat(document.get("operationId").asText()).isEqualTo("9001");
        assertThat(document.get("sandboxId").asText()).isEqualTo("7001");
        assertThat(document.get("tenantId").asText()).isEqualTo("10");
        assertThat(document.get("sourceAppId").asText()).isEqualTo("2");
        assertThat(document.get("fencingToken").asText()).isEqualTo("7");
        assertThat(document.get("templateDigest").asText()).isEqualTo(TEMPLATE_DIGEST);
        assertThat(document.get("profileDigest").asText()).isEqualTo(PROFILE_DIGEST);
        assertThat(document.get("routeBindingDigest").asText()).isEqualTo(BINDING_DIGEST);
        assertThat(document.get("payload").get("ttlSeconds").asLong()).isEqualTo(1800L);
        assertThat(document.get("callbackCapability").get("capabilityNonceDigest").asText())
                .isEqualTo(REQUEST_DIGEST);
        assertThat(document.has("traceparent")).isFalse();
    }

    @Test
    void encodesRenewExpiryAsIsoInstant() throws Exception {
        Instant expiresAt = NOW.plus(Duration.ofMinutes(15));
        var request = new SandboxRenewProviderRequest(
                new SandboxProviderInstanceReference("session-7001"),
                expiresAt);

        JsonNode payload = objectMapper.readTree(
                codec.encode(context(SandboxOperationType.SANDBOX_RENEW), request).body()).get("payload");

        assertThat(payload.get("expiresAt").isTextual()).isTrue();
        assertThat(payload.get("expiresAt").asText()).isEqualTo(expiresAt.toString());
    }

    @Test
    void decodesTypedSucceededResultAndRejectsMismatchedIdentity() {
        var context = context(SandboxOperationType.SANDBOX_CREATE);
        var request = new SandboxCreateProviderRequest(
                7001L,
                TEMPLATE_DIGEST,
                PROFILE_DIGEST,
                Duration.ofMinutes(30));
        byte[] response = ("""
                {"schemaVersion":"sandbox-function-v1","operationId":"9001",\
                "requestId":"sandbox-request-9001","status":"SUCCEEDED",\
                "receipt":{"providerRequestId":"runtime-9001","acceptedAt":"2026-09-11T12:00:01Z"},\
                "result":{"logicalSandboxId":"7001","reference":"session-7001",\
                "providerScopeTag":"provider-scope-tag-7001","status":"RUNNING",\
                "expiresAt":"2026-09-11T13:00:00Z"}}
                """).getBytes(StandardCharsets.UTF_8);

        SandboxProviderOperationResult result = codec.decode(
                context,
                request,
                new SandboxFunctionRuntimeExchange(
                        200,
                        response,
                        URI.create("https://runtime.example/operations")));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        var completed = (SandboxProviderOperationResult.Completed) result;
        assertThat(completed.result()).isInstanceOf(SandboxProviderInstanceView.class);
        assertThat(((SandboxProviderInstanceView) completed.result()).reference().value()).isEqualTo("session-7001");

        byte[] mismatch = new String(response, StandardCharsets.UTF_8)
                .replace("\"operationId\":\"9001\"", "\"operationId\":\"9002\"")
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> codec.decode(
                context,
                request,
                new SandboxFunctionRuntimeExchange(200, mismatch, URI.create("https://runtime.example/operations"))))
                .hasMessageContaining("operation identity");
    }

    @Test
    void rejectsRequestWhoseMethodDoesNotMatchOperationIdentity() {
        var context = context(SandboxOperationType.FILE_STAT);
        var request = new SandboxCreateProviderRequest(
                7001L,
                TEMPLATE_DIGEST,
                PROFILE_DIGEST,
                Duration.ofMinutes(30));

        assertThatThrownBy(() -> codec.encode(context, request))
                .hasMessageContaining("operation type");
    }

    @Test
    void roundTripsFileWatchCursorEventsAndGap() throws Exception {
        var context = context(SandboxOperationType.FILE_WATCH);
        var request = new SandboxFileWatchRequest(
                new SandboxProviderInstanceReference("session-7001"),
                new SandboxWorkspacePath("project"),
                true,
                SandboxFileWatchAction.POLL,
                Optional.of("watch-7001-a"),
                4,
                Duration.ofSeconds(2));

        JsonNode encoded = objectMapper.readTree(codec.encode(context, request).body()).get("payload");
        assertThat(encoded.get("action").asText()).isEqualTo("POLL");
        assertThat(encoded.get("watchId").asText()).isEqualTo("watch-7001-a");
        assertThat(encoded.get("afterSequence").asLong()).isEqualTo(4);
        assertThat(encoded.get("waitTimeout").asText()).isEqualTo("PT2S");

        byte[] response = ("""
                {"schemaVersion":"sandbox-function-v1","operationId":"9001",\
                "requestId":"sandbox-request-9001","status":"SUCCEEDED",\
                "receipt":{"providerRequestId":"runtime-9001","acceptedAt":"2026-09-11T12:00:01Z"},\
                "result":{"path":"project","watchId":"watch-7001-a","sequence":5,\
                "attached":true,"gap":true,"events":[{"sequence":5,"path":"project/a.txt",\
                "eventType":"OVERFLOW","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",\
                "gap":true,"occurredAt":"2026-09-11T12:00:02Z"}]}}
                """).getBytes(StandardCharsets.UTF_8);

        SandboxProviderOperationResult decoded = codec.decode(
                context,
                request,
                new SandboxFunctionRuntimeExchange(200, response, URI.create("https://runtime.example/operations")));

        SandboxFileWatch watch = (SandboxFileWatch) ((SandboxProviderOperationResult.Completed) decoded).result();
        assertThat(watch.sequence()).isEqualTo(5);
        assertThat(watch.attached()).isTrue();
        assertThat(watch.gap()).isTrue();
        assertThat(watch.events()).singleElement().satisfies(event -> {
            assertThat(event.path().value()).isEqualTo("project/a.txt");
            assertThat(event.eventType()).isEqualTo("OVERFLOW");
            assertThat(event.gap()).isTrue();
        });
    }

    @Test
    void givesEachSessionReplacementStageAnIndependentIdempotencySlot() throws Exception {
        var context = context(SandboxOperationType.SANDBOX_RENEW);
        Instant expiresAt = NOW.plus(Duration.ofDays(2));
        var prepare = new SandboxFunctionRuntimeSessionReplacementRequest(
                new SandboxProviderInstanceReference("session-old"),
                expiresAt,
                SandboxFunctionRuntimeSessionReplacementStage.PREPARE,
                2L,
                "workspace-7001",
                SandboxInstanceStatus.RUNNING);
        var activate = new SandboxFunctionRuntimeSessionReplacementRequest(
                new SandboxProviderInstanceReference("session-new"),
                expiresAt,
                SandboxFunctionRuntimeSessionReplacementStage.ACTIVATE,
                2L,
                "workspace-7001",
                SandboxInstanceStatus.RUNNING);

        JsonNode prepareDocument = objectMapper.readTree(codec.encode(context, prepare).body());
        JsonNode activateDocument = objectMapper.readTree(codec.encode(context, activate).body());

        assertThat(prepareDocument.get("operation").asText()).isEqualTo("SANDBOX_RENEW");
        assertThat(prepareDocument.get("requestId").asText())
                .isEqualTo("sandbox-request-9001-replacement-prepare");
        assertThat(prepareDocument.get("idempotencyKey").asText()).endsWith(":runtime-replacement-prepare");
        assertThat(prepareDocument.get("payload").get("sessionReplacementStage").asText()).isEqualTo("PREPARE");
        assertThat(activateDocument.get("requestId").asText())
                .isEqualTo("sandbox-request-9001-replacement-activate");
        assertThat(activateDocument.get("idempotencyKey").asText()).endsWith(":runtime-replacement-activate");
        assertThat(activateDocument.get("providerResourceAttemptTag").asText())
                .startsWith("session_replacement-");
    }
}
