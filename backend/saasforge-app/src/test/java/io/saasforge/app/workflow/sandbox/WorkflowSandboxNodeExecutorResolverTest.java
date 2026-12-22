package io.saasforge.app.workflow.sandbox;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowSandboxNodeExecutorResolverTest {

    private static final Instant NOW = Instant.parse("2026-08-28T03:00:00Z");
    private static final String DIGEST = "sha256:" + "b".repeat(64);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final CapturingSandboxExecutionFacade facade = new CapturingSandboxExecutionFacade();
    private final WorkflowSandboxNodeExecutorResolver resolver = new WorkflowSandboxNodeExecutorResolver(
            facade,
            new FixedWorkflowInstanceRepository(new WorkflowInstance(101L, 202L, 303L, "sandbox_flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 4, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64))),
            OBJECT_MAPPER,
            Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void supportsOnlySandboxNodes() {
        assertThat(resolver.resolve(sandboxNode())).isPresent();
        assertThat(resolver.resolve(node("tool", WorkflowNodeType.TOOL, Map.of()))).isEmpty();
        assertThat(resolver.resolve(node("agent", WorkflowNodeType.AGENT, Map.of()))).isEmpty();
    }

    @Test
    void executesSandboxNodeWithPersistedWorkflowScopeAndSafeOutput() {
        facade.nextResult = new SandboxExecutionResult(
                SandboxExecutionResult.Status.SUCCEEDED,
                501L,
                502L,
                503L,
                0,
                Map.of("outputs", Map.of("workspace/result.json", "{\"name\":\"ACME\"}")),
                List.of(new SandboxArtifactReference(
                        601L,
                        501L,
                        "OUTPUT",
                        new SandboxWorkspacePath("workspace/result.json"),
                        "workflow-result",
                        "application/json",
                        15,
                        DIGEST
                )),
                Map.of("cpuMillis", 19L),
                null,
                false
        );

        WorkflowNodeExecutionResult result = resolver.resolve(sandboxNode()).orElseThrow()
                .execute(new WorkflowNodeExecutionContext(101L, 303L, 404L, "normalize", WorkflowNodeType.SANDBOX, Map.of(
                                "rawName", "Acme Limited",
                                "requestId", "REQ-2001"
                        ), sandboxNode().config(), Map.of(), 2, java.time.Instant.parse("2026-09-01T00:00:00Z")));

        ExecuteSandboxProcessCommand command = facade.commands.getFirst();
        assertThat(command.authority()).isInstanceOfSatisfying(
                SandboxExecutionAuthority.System.class,
                authority -> {
                    assertThat(authority.scope()).isEqualTo(new SandboxRuntimeScope(101L, 202L));
                    assertThat(authority.actorType()).isEqualTo("WORKFLOW");
                    assertThat(authority.actorId()).isNull();
                    assertThat(authority.executionReference())
                            .isEqualTo("workflow:303:node-run:404:attempt:2");
                }
        );
        assertThat(command.ownerType()).isEqualTo(WorkflowSandboxNodeExecutorResolver.OWNER_TYPE);
        assertThat(command.ownerRef()).isEqualTo("workflow:303:node-run:404");
        assertThat(command.templateCode()).isEqualTo("workflow-python");
        assertThat(command.templateVersion()).isEqualTo(2);
        assertThat(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build().valueToTree(command).path("resourceScopes").path("template").asText()).isEqualTo("GLOBAL");
        assertThat(command.profileCode()).isEqualTo("small");
        assertThat(command.profileVersion()).isEqualTo(3);
        assertThat(command.providerRouteCode()).isEqualTo("tenant-default");
        assertThat(command.providerRouteVersion()).isEqualTo(4);
        assertThat(command.process().executable()).isEqualTo("python3");
        assertThat(command.process().args())
                .containsExactly("runner.py", "workspace/request.json", "workspace/result.json");
        assertThat(command.process().environmentLiterals()).containsEntry("MODE", "normalize");
        assertThat(command.outputPaths()).containsExactly("workspace/result.json");
        assertThat(command.idempotencyKey()).startsWith("workflow-sandbox:404:");
        assertThat(command.idempotencyKey().length()).isLessThan(64);

        var inputArtifact = command.inlineInputArtifacts().getFirst();
        assertThat(inputArtifact.targetPath().value()).isEqualTo("workspace/request.json");
        assertThat(inputArtifact.classification()).isEqualTo("WORKFLOW_SANDBOX_REQUEST");
        String requestJson = new String(inputArtifact.bytes(), StandardCharsets.UTF_8);
        assertThat(requestJson).contains("\"schemaVersion\":\"saasforge-workflow-sandbox-request-v1\"");
        assertThat(requestJson).contains("\"tenantId\":\"101\"");
        assertThat(requestJson).contains("\"sourceAppId\":\"202\"");
        assertThat(requestJson).contains("\"workflowInstanceId\":\"303\"");
        assertThat(requestJson).contains("\"nodeRunId\":\"404\"");
        assertThat(requestJson).contains("\"arguments\":{\"name\":\"Acme Limited\",\"source\":\"workflow\"}");
        assertThat(requestJson).doesNotContain("untrusted");

        assertThat(result).isInstanceOf(WorkflowNodeExecutionResult.Succeeded.class);
        WorkflowNodeExecutionResult.Succeeded succeeded = (WorkflowNodeExecutionResult.Succeeded) result;
        assertThat(succeeded.selectedPorts()).containsExactly("ok");
        assertThat(succeeded.usage()).containsEntry("cpuMillis", 19L);
        assertThat(succeeded.outputRefs())
                .containsEntry("schemaVersion", WorkflowSandboxNodeExecutorResolver.RESULT_SCHEMA_VERSION)
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("sideEffectMayHaveOccurred", false);
        @SuppressWarnings("unchecked")
        Map<String, Object> sandbox = (Map<String, Object>) succeeded.outputRefs().get("sandbox");
        assertThat(sandbox)
                .containsEntry("sandboxId", "501")
                .containsEntry("processId", "502")
                .containsEntry("operationId", "503")
                .containsEntry("exitCode", 0);
    }

    @Test
    void mapsFailedSandboxResultToTerminalFailureWithoutDroppingSafeCode() {
        facade.nextResult = new SandboxExecutionResult(
                SandboxExecutionResult.Status.FAILED,
                501L,
                502L,
                503L,
                1,
                Map.of(),
                List.of(),
                Map.of(),
                new SandboxError(
                        "SANDBOX_PROCESS_FAILED",
                        SandboxErrorCategory.PERMANENT,
                        "Sandbox process failed",
                        false
                ),
                true
        );

        WorkflowNodeExecutionResult result = resolver.resolve(sandboxNode()).orElseThrow()
                .execute(context(sandboxNode()));

        assertThat(result).isInstanceOfSatisfying(
                WorkflowNodeExecutionResult.TerminalFailure.class,
                failure -> {
                    assertThat(failure.errorCode()).isEqualTo("SANDBOX_PROCESS_FAILED");
                    assertThat(failure.safeSummary()).isEqualTo("Sandbox process failed");
                }
        );
    }

    @Test
    void mapsTimeoutToRetryableFailureWhenNodeConfigOptsIn() {
        facade.nextResult = new SandboxExecutionResult(
                SandboxExecutionResult.Status.TIMED_OUT,
                501L,
                502L,
                503L,
                null,
                Map.of(),
                List.of(),
                Map.of(),
                new SandboxError(
                        "SANDBOX_PROCESS_WAIT_TIMEOUT",
                        SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "Sandbox process wait timed out",
                        false
                ),
                true
        );

        WorkflowNodeExecutionResult result = resolver.resolve(sandboxNodeWithRetry()).orElseThrow()
                .execute(context(sandboxNodeWithRetry()));

        assertThat(result).isInstanceOfSatisfying(
                WorkflowNodeExecutionResult.RetryableFailure.class,
                failure -> {
                    assertThat(failure.errorCode()).isEqualTo("SANDBOX_PROCESS_WAIT_TIMEOUT");
                    assertThat(failure.category()).isEqualTo("TIMEOUT");
                    assertThat(failure.retryAfter()).isEqualTo(NOW.plusSeconds(30));
                }
        );
    }

    @Test
    void mapsInvalidSandboxNodeConfigToSafeTerminalFailure() {
        WorkflowNodeTemplate invalid = node("normalize", WorkflowNodeType.SANDBOX, Map.of(
                "sandbox", Map.of(
                        "template", Map.of("code", "workflow-python")
                ),
                "sourceAppId", 999L,
                "appCode", "untrusted"
        ));

        WorkflowNodeExecutionResult result = resolver.resolve(invalid).orElseThrow()
                .execute(context(invalid));

        assertThat(result).isInstanceOfSatisfying(
                WorkflowNodeExecutionResult.TerminalFailure.class,
                failure -> {
                    assertThat(failure.errorCode()).isEqualTo(WorkflowSandboxNodeExecutorResolver.CONFIG_INVALID);
                    assertThat(failure.safeSummary()).isEqualTo(WorkflowSandboxNodeExecutorResolver.CONFIG_INVALID);
                }
        );
        assertThat(facade.commands).isEmpty();
    }

    @Test
    void graphRejectsUnknownScopedFieldsButSharedUnscopedParserKeepsItsContract() {
        for (String path : List.of("", "/template", "/profile", "/providerRoute", "/process", "/process/limits", "/request")) {
            tools.jackson.databind.node.ObjectNode sandbox = OBJECT_MAPPER.valueToTree(sandboxNode().config().get("sandbox"));
            ((tools.jackson.databind.node.ObjectNode) sandbox.at(path)).put("unsupportedExecutionField", true);
            assertThatThrownBy(() -> io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfigParser.parseScoped(sandbox, "WORKFLOW"))
                    .as("unknown field at %s", path).isInstanceOf(IllegalArgumentException.class);
            assertThat(io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfigParser.parse(sandbox, "WORKFLOW")).isNotNull();
        }
    }

    @Test
    void publishConfigParserRejectsInvalidRuntimeRetryOptions() {
        Map<String, Object> values = new java.util.LinkedHashMap<>(sandboxNode().config());
        values.put("retryAfterSeconds", 0);
        assertThatThrownBy(() -> WorkflowSandboxNodeExecutorResolver.parseConfig(values, OBJECT_MAPPER))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("retryAfterSeconds");
    }

    @Test
    void graphRejectsMissingScopeAndTopLevelSandboxAliasesBeforeExecution() {
        Map<String, Object> canonical = sandboxNode().config();
        @SuppressWarnings("unchecked")
        Map<String, Object> sandbox = (Map<String, Object>) canonical.get("sandbox");
        for (String reference : List.of("template", "profile", "providerRoute")) {
            Map<String, Object> missing = new java.util.LinkedHashMap<>(sandbox);
            @SuppressWarnings("unchecked")
            Map<String, Object> resource = new java.util.LinkedHashMap<>((Map<String, Object>) sandbox.get(reference));
            resource.remove("scope");
            missing.put(reference, resource);
            WorkflowNodeTemplate invalid = node("normalize", WorkflowNodeType.SANDBOX, Map.of("sandbox", missing));
            assertThat(resolver.resolve(invalid).orElseThrow().execute(context(invalid)))
                    .isInstanceOfSatisfying(WorkflowNodeExecutionResult.TerminalFailure.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo(WorkflowSandboxNodeExecutorResolver.CONFIG_INVALID));
        }
        for (Map<String, Object> alias : List.<Map<String, Object>>of(sandbox, Map.of("sandbox_config", sandbox),
                Map.of("sandbox", sandbox, "template", sandbox.get("template")))) {
            WorkflowNodeTemplate invalid = node("normalize", WorkflowNodeType.SANDBOX, alias);
            assertThat(resolver.resolve(invalid).orElseThrow().execute(context(invalid)))
                    .isInstanceOf(WorkflowNodeExecutionResult.TerminalFailure.class);
        }
        assertThat(facade.commands).isEmpty();
    }

    private static WorkflowNodeExecutionContext context(WorkflowNodeTemplate node) {
        return new WorkflowNodeExecutionContext(101L, 303L, 404L, node.nodeKey(), node.nodeType(), Map.of("rawName", "Acme Limited"), node.config(), Map.of(), 1, java.time.Instant.parse("2026-09-01T00:00:00Z"));
    }

    private static WorkflowNodeTemplate sandboxNodeWithRetry() {
        return node("normalize", WorkflowNodeType.SANDBOX, withRetry(sandboxNode().config()));
    }

    private static Map<String, Object> withRetry(Map<String, Object> config) {
        return Map.ofEntries(
                Map.entry("sandbox", config.get("sandbox")),
                Map.entry("arguments", config.get("arguments")),
                Map.entry("argumentRefs", config.get("argumentRefs")),
                Map.entry("retryOnTimeout", true),
                Map.entry("retryAfterSeconds", 30)
        );
    }

    private static WorkflowNodeTemplate sandboxNode() {
        return node("normalize", WorkflowNodeType.SANDBOX, Map.ofEntries(
                Map.entry("sandbox", Map.ofEntries(
                        Map.entry("template", Map.of("scope", "GLOBAL", "code", "workflow-python", "version", 2)),
                        Map.entry("profile", Map.of("scope", "APP", "code", "small", "version", 3)),
                        Map.entry("providerRoute", Map.of("scope", "GLOBAL", "code", "tenant-default", "version", 4)),
                        Map.entry("process", Map.of(
                                "executable", "python3",
                                "args", List.of("runner.py", "workspace/request.json", "workspace/result.json"),
                                "cwd", "workspace",
                                "environmentLiterals", Map.of("MODE", "normalize"),
                                "limits", Map.of(
                                        "cpuCount", 1,
                                        "memoryBytes", 512 * 1024 * 1024L,
                                        "outputBytes", 1024 * 1024L,
                                        "wallClockTimeoutMillis", 30_000L
                                )
                        )),
                        Map.entry("request", Map.of(
                                "path", "workspace/request.json",
                                "contentType", "application/json",
                                "classification", "WORKFLOW_SANDBOX_REQUEST"
                        )),
                        Map.entry("outputPaths", List.of("workspace/result.json")),
                        Map.entry("waitTimeoutMillis", 30_000L)
                )),
                Map.entry("arguments", Map.of("source", "workflow")),
                Map.entry("argumentRefs", Map.of("name", "rawName")),
                Map.entry("successPorts", List.of("ok")),
                Map.entry("sourceAppId", 999L),
                Map.entry("appCode", "untrusted")
        ));
    }

    private static WorkflowNodeTemplate node(
            String key,
            WorkflowNodeType nodeType,
            Map<String, Object> config
    ) {
        return new WorkflowNodeTemplate(
                key,
                key,
                nodeType,
                WorkflowOwnerType.PLATFORM,
                key,
                10,
                true,
                Map.of(),
                Map.of(),
                config,
                Map.of()
        );
    }

    private static final class CapturingSandboxExecutionFacade implements SandboxExecutionFacade {

        private final List<ExecuteSandboxProcessCommand> commands = new ArrayList<>();
        private SandboxExecutionResult nextResult;
        private RuntimeException failure;

        @Override
        public SandboxExecutionResult executeAndWait(ExecuteSandboxProcessCommand command) {
            commands.add(command);
            if (failure != null) {
                throw failure;
            }
            return nextResult;
        }
    }

    private static final class FixedWorkflowInstanceRepository implements WorkflowInstanceRepository {
        @Override
        public io.saasforge.workflow.core.WorkflowInstancePage page(io.saasforge.workflow.core.WorkflowInstancePageQuery query) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.page");
        }
        @Override
        public boolean existsActiveByTemplate(Long sourceAppId, Long tenantId, String flowCode, int flowVersion) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.existsActiveByTemplate");
        }
        @Override
        public boolean existsActiveByAppTemplate(Long sourceAppId, String flowCode, int flowVersion) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.existsActiveByAppTemplate");
        }






        private final WorkflowInstance instance;

        private FixedWorkflowInstanceRepository(WorkflowInstance instance) {
            this.instance = instance;
        }

        @Override
        public void save(WorkflowInstance instance) {
            throw new UnsupportedOperationException("read-only test repository");
        }

        @Override
        public Optional<WorkflowInstance> findById(Long instanceId) {
            return this.instance.instanceId().equals(instanceId) ? Optional.of(this.instance) : Optional.empty();
        }

        @Override
        public Optional<WorkflowInstance> findById(Long tenantId, Long instanceId) {
            return this.instance.tenantId().equals(tenantId) && this.instance.instanceId().equals(instanceId)
                    ? Optional.of(this.instance)
                    : Optional.empty();
        }

        @Override
        public Optional<WorkflowInstance> findByIdForUpdate(Long tenantId, Long instanceId) {
            return findById(tenantId, instanceId);
        }
    }
}
