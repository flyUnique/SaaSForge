package io.saasforge.app.sandbox.fileparsing;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite;
import io.saasforge.fileparsing.core.stage.FileParseInputItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsingSandboxStageExecutorTest {

    private static final String DIGEST = "sha256:" + "a".repeat(64);

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final CapturingSandboxExecutionFacade facade = new CapturingSandboxExecutionFacade();
    private final FileParsingSandboxConfiguration.FileParsingSandboxProperties properties = properties();
    private final FileParsingSandboxStageExecutor executor = new FileParsingSandboxStageExecutor(
            facade,
            objectMapper,
            properties
    );

    @Test
    void executesStageThroughSandboxProcessAndParsesResultEnvelope() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"SUCCEEDED","safePayload":{"normalizedName":"Acme","score":91},"issues":[{"code":"LOW_CONFIDENCE","severity":"WARN","path":"$.name","message":"needs review"}]}
                """);

        FileParseProcessorResult result = executor.execute(context(2L, Map.of("documentText", "Acme", "pageCount", 2)));

        assertThat(result.outcome()).isEqualTo(FileParseStageOutcome.SUCCEEDED);
        assertThat(result.safePayload())
                .containsEntry("normalizedName", "Acme")
                .containsEntry("score", 91);
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.issueCode()).isEqualTo("SANDBOX_STAGE_ISSUE");
            assertThat(issue.severity()).isEqualTo(FileParseIssueSeverity.WARNING);
            assertThat(issue.safeMessage()).isEqualTo(
                    "Sandbox file parse stage reported a warning: SANDBOX_STAGE_ISSUE"
            );
            assertThat(issue.privateDetailRef()).isNull();
            assertThat(issue.tenantId()).isEqualTo(10L);
            assertThat(issue.sourceAppId()).isEqualTo(2L);
            assertThat(issue.requestId()).isEqualTo(301L);
            assertThat(issue.raisedByType()).isEqualTo("SYSTEM");
            assertThat(issue.raisedById()).isNull();
            assertThat(issue.raisedByRef()).isEqualTo("sandbox/file-parse-stage:301:EXTRACT");
        });

        ExecuteSandboxProcessCommand command = facade.commands.getFirst();
        assertThat(command.authority()).isInstanceOfSatisfying(
                SandboxExecutionAuthority.System.class,
                authority -> {
                    assertThat(authority.scope()).isEqualTo(new SandboxRuntimeScope(10L, 2L));
                    assertThat(authority.actorType()).isEqualTo("FILE_PARSE_STAGE");
                    assertThat(authority.actorId()).isNull();
                    assertThat(authority.executionReference()).isEqualTo("301:EXTRACT");
                }
        );
        assertThat(command.ownerType()).isEqualTo("FILE_PARSE_STAGE");
        assertThat(command.ownerRef()).isEqualTo("301:EXTRACT");
        assertThat(command.templateCode()).isEqualTo("file-parse-python");
        assertThat(command.templateVersion()).isEqualTo(2);
        assertThat(command.profileCode()).isEqualTo("file-parse-small");
        assertThat(command.profileVersion()).isEqualTo(3);
        assertThat(command.providerRouteCode()).isEqualTo("file-parse-default");
        assertThat(command.providerRouteVersion()).isEqualTo(4);
        assertThat(command.process().executable()).isEqualTo("python3");
        assertThat(command.process().args())
                .containsExactly("runner.py", "workspace/request.json", "workspace/result.json");
        assertThat(command.process().cwd().value()).isEqualTo("workspace");
        assertThat(command.outputPaths()).containsExactly("workspace/result.json");
        assertThat(command.idempotencyKey()).startsWith("sha256:");
        assertThat(command.waitTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(command.toString()).doesNotContain("Acme");

        assertThat(command.inlineInputArtifacts()).singleElement().satisfies(input -> {
            assertThat(input.targetPath().value()).isEqualTo("workspace/request.json");
            assertThat(input.safeFilename()).isEqualTo("request.json");
            assertThat(input.contentType()).isEqualTo("application/json");
            assertThat(input.classification()).isEqualTo("FILE_PARSE_STAGE_REQUEST");
            String requestJson = new String(input.bytes(), StandardCharsets.UTF_8);
            assertThat(input.digest()).isEqualTo(digest(input.bytes()));
            assertThat(requestJson).contains("\"tenantId\":\"10\"");
            assertThat(requestJson).contains("\"sourceAppId\":\"2\"");
            assertThat(requestJson).contains("\"requestId\":\"301\"");
            assertThat(requestJson).contains("\"stageCode\":\"EXTRACT\"");
            assertThat(requestJson).contains("\"safeInputs\":{\"documentText\":\"Acme\",\"pageCount\":2}");
            assertThat(requestJson).contains("\"safeParameters\":{\"maxImageWidth\":640,\"strategy\":\"strict\"}");
        });
    }

    @Test
    void rejectsUnknownResultFieldsWithoutLeakingSandboxOutput() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"SUCCEEDED","safePayload":{},"issues":[],"debug":"raw-secret-output"}
                """);

        assertThatThrownBy(() -> executor.execute(context(2L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sandbox file parse result is invalid")
                .hasMessageNotContaining("raw-secret-output");
    }

    @Test
    void doesNotPersistSandboxIssueMessageAsSafeMessage() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"FAILED","safePayload":{},"issues":[{"code":"LOW_CONFIDENCE","severity":"WARN","path":"$.name","message":"raw-secret"}]}
                """);

        FileParseProcessorResult result = executor.execute(context(2L));

        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.issueCode()).isEqualTo("SANDBOX_STAGE_ISSUE");
            assertThat(issue.safeMessage()).isEqualTo(
                    "Sandbox file parse stage reported a warning: SANDBOX_STAGE_ISSUE"
            );
            assertThat(issue.safeMessage()).doesNotContain("raw-secret");
            assertThat(issue.privateDetailRef()).isNull();
        });
    }

    @Test
    void normalizesSecretLikeSandboxIssueCodeAndPathBeforePersisting() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"FAILED","safePayload":{},"issues":[{"code":"CHANGE_ME_AWS_ACCESS_KEY_EXAMPLE","severity":"ERROR","path":"$.CHANGE_ME_AWS_ACCESS_KEY_EXAMPLE","message":"raw-secret"}]}
                """);

        FileParseProcessorResult result = executor.execute(context(2L));

        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.issueCode()).isEqualTo("SANDBOX_STAGE_ISSUE");
            assertThat(issue.safeMessage()).isEqualTo(
                    "Sandbox file parse stage reported a blocking issue: SANDBOX_STAGE_ISSUE"
            );
            assertThat(issue.safeMessage()).doesNotContain("raw-secret");
            assertThat(issue.safeMessage()).doesNotContain("CHANGE_ME_AWS_ACCESS_KEY_EXAMPLE");
            assertThat(issue.privateDetailRef()).isNull();
        });
    }

    @Test
    void rejectsOversizedInlineResultWithoutLeakingContent() {
        properties.setMaxResultBytes(8);
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"SUCCEEDED","safePayload":{"secret":"large-value"},"issues":[]}
                """);

        assertThatThrownBy(() -> executor.execute(context(2L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sandbox file parse result is too large")
                .hasMessageNotContaining("large-value");
    }

    @Test
    void mapsNonzeroExitToFailedSafeIssue() {
        facade.nextResult = new SandboxExecutionResult(
                SandboxExecutionResult.Status.FAILED,
                101L,
                102L,
                103L,
                17,
                Map.of("status", "EXITED", "exitCode", 17),
                List.of(),
                Map.of(),
                null,
                false
        );

        FileParseProcessorResult result = executor.execute(context(2L));

        assertThat(result.outcome()).isEqualTo(FileParseStageOutcome.FAILED);
        assertThat(result.safePayload()).isEmpty();
        assertThat(result.issues()).singleElement()
                .extracting(FileParseIssue::issueCode)
                .isEqualTo("SANDBOX_PROCESS_FAILED");
    }

    @Test
    void mapsTimeoutOrUnknownToTimeoutSafeIssue() {
        facade.nextResult = new SandboxExecutionResult(
                SandboxExecutionResult.Status.UNKNOWN,
                101L,
                102L,
                103L,
                null,
                Map.of(),
                List.of(),
                Map.of(),
                new SandboxError(
                        "SANDBOX_PROCESS_WAIT_UNKNOWN",
                        SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "Sandbox process wait result is unknown",
                        false
                ),
                true
        );

        FileParseProcessorResult result = executor.execute(context(2L));

        assertThat(result.outcome()).isEqualTo(FileParseStageOutcome.TIMEOUT);
        assertThat(result.issues()).singleElement()
                .extracting(FileParseIssue::issueCode)
                .isEqualTo("SANDBOX_PROCESS_WAIT_UNKNOWN");
    }

    @Test
    void mapsErrorSeverityToBlockingWorkspaceIssue() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"FAILED","safePayload":{},"issues":[{"code":"INVALID_DOCUMENT","severity":"ERROR","path":null,"message":"cannot parse document"}]}
                """);

        FileParseProcessorResult result = executor.execute(context(2L));

        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.severity()).isEqualTo(FileParseIssueSeverity.BLOCKING);
            assertThat(issue.blocking()).isTrue();
        });
    }

    @Test
    void rejectsUnknownIssueSeverityWithoutEchoingSandboxOutput() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"FAILED","safePayload":{},"issues":[{"code":"INVALID_DOCUMENT","severity":"DANGEROUS_RAW_SECRET","path":null,"message":"cannot parse document"}]}
                """);

        assertThatThrownBy(() -> executor.execute(context(2L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported issue severity")
                .hasMessageNotContaining("DANGEROUS_RAW_SECRET");
    }

    @Test
    void sourceAppSpecificBindingAndIdempotencyPreventCrossAppReuse() {
        properties.getAppBindings().put("2", binding("file-parse-small", 3, "e2b-route", 4));
        properties.getAppBindings().put("3", binding("file-parse-large", 5, "cloud-function-route", 6));
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","outcome":"SUCCEEDED","safePayload":{},"issues":[]}
                """);

        executor.execute(context(2L));
        executor.execute(context(3L));

        assertThat(facade.commands).hasSize(2);
        assertThat(facade.commands.get(0).profileCode()).isEqualTo("file-parse-small");
        assertThat(facade.commands.get(0).profileVersion()).isEqualTo(3);
        assertThat(facade.commands.get(0).providerRouteCode()).isEqualTo("e2b-route");
        assertThat(facade.commands.get(0).providerRouteVersion()).isEqualTo(4);
        assertThat(facade.commands.get(1).profileCode()).isEqualTo("file-parse-large");
        assertThat(facade.commands.get(1).profileVersion()).isEqualTo(5);
        assertThat(facade.commands.get(1).providerRouteCode()).isEqualTo("cloud-function-route");
        assertThat(facade.commands.get(1).providerRouteVersion()).isEqualTo(6);
        assertThat(facade.commands.get(0).idempotencyKey())
                .isNotEqualTo(facade.commands.get(1).idempotencyKey());
    }

    private SandboxExecutionResult successResult(String resultJson) {
        return new SandboxExecutionResult(
                SandboxExecutionResult.Status.SUCCEEDED,
                101L,
                102L,
                103L,
                0,
                Map.of(
                        "status", "EXITED",
                        "exitCode", 0,
                        "outputs", Map.of("workspace/result.json", resultJson.trim())
                ),
                List.of(new SandboxArtifactReference(
                        201L,
                        101L,
                        "OUTPUT",
                        new SandboxWorkspacePath("workspace/result.json"),
                        "result-file",
                        "application/json",
                        resultJson.length(),
                        DIGEST
                )),
                Map.of("cpuMillis", 5L),
                null,
                false
        );
    }

    private FileParseProcessorContext context(Long sourceAppId) {
        return context(sourceAppId, Map.of("documentText", "Acme"));
    }

    private FileParseProcessorContext context(Long sourceAppId, Map<String, Object> safeInputs) {
        return new FileParseProcessorContext(
                10L,
                sourceAppId,
                301L,
                FileParseStageCode.EXTRACT,
                safeInputs,
                Map.of("maxImageWidth", 640, "strategy", "strict"),
                null,
                new RecordingWorkspaceWriter()
        );
    }

    private static FileParsingSandboxConfiguration.FileParsingSandboxProperties properties() {
        FileParsingSandboxConfiguration.FileParsingSandboxProperties properties =
                new FileParsingSandboxConfiguration.FileParsingSandboxProperties();
        properties.setTemplateCode("file-parse-python");
        properties.setTemplateVersion(2);
        properties.setProfileCode("file-parse-small");
        properties.setProfileVersion(3);
        properties.setProviderRouteCode("file-parse-default");
        properties.setProviderRouteVersion(4);
        properties.setExecutable("python3");
        properties.setArgs(List.of("runner.py", "workspace/request.json", "workspace/result.json"));
        properties.setCwd("workspace");
        properties.setRequestPath("workspace/request.json");
        properties.setResultPath("workspace/result.json");
        properties.setWaitTimeout(Duration.ofSeconds(20));
        properties.setMaxResultBytes(4096);
        return properties;
    }

    private static FileParsingSandboxConfiguration.FileParsingSandboxProperties.Binding binding(
            String profileCode,
            int profileVersion,
            String providerRouteCode,
            int providerRouteVersion
    ) {
        FileParsingSandboxConfiguration.FileParsingSandboxProperties.Binding binding =
                new FileParsingSandboxConfiguration.FileParsingSandboxProperties.Binding();
        binding.setProfileCode(profileCode);
        binding.setProfileVersion(profileVersion);
        binding.setProviderRouteCode(providerRouteCode);
        binding.setProviderRouteVersion(providerRouteVersion);
        return binding;
    }

    private static String digest(byte[] bytes) {
        try {
            MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
            return "sha256:" + HexFormat.of().formatHex(messageDigest.digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static final class CapturingSandboxExecutionFacade implements SandboxExecutionFacade {
        private final List<ExecuteSandboxProcessCommand> commands = new ArrayList<>();
        private SandboxExecutionResult nextResult;

        @Override
        public SandboxExecutionResult executeAndWait(ExecuteSandboxProcessCommand command) {
            commands.add(command);
            return nextResult;
        }
    }

    private static final class RecordingWorkspaceWriter implements FileParseWorkspaceWriter {
        private long nextIssueId = 1L;

        @Override
        public FileParseInputItem addInputItem(FileParseInputItemWrite command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileParseArtifact addArtifact(FileParseArtifactWrite command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileParseArtifactRelation addArtifactRelation(FileParseArtifactRelationWrite command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileParseCandidateItem addCandidateItem(FileParseCandidateItemWrite command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileParseIssue addIssue(FileParseIssueWrite command) {
            return new FileParseIssue(
                    nextIssueId++,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.stageReceiptId(),
                    command.groupId(),
                    command.candidateItemId(),
                    command.artifactId(),
                    command.issueCode(),
                    command.severity(),
                    command.severity() == FileParseIssueSeverity.BLOCKING,
                    command.retryable(),
                    command.safeMessage(),
                    command.privateDetailRef(),
                    command.actorType(),
                    command.actorId(),
                    command.actorRef(),
                    Instant.parse("2026-09-01T00:00:00Z")
            );
        }

        @Override
        public io.saasforge.fileparsing.core.workspace.FileParseGroup upsertGroup(
                io.saasforge.fileparsing.core.stage.FileParseGroupWrite command
        ) {
            throw new AssertionError("Sandbox processor must not write groups directly");
        }

        @Override
        public void replaceGroupItems(
                io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite command
        ) {
            throw new AssertionError("Sandbox processor must not write groups directly");
        }

        @Override
        public FileParseCheckpoint openCheckpoint(FileParseCheckpointWrite command) {
            throw new UnsupportedOperationException();
        }
    }
}
