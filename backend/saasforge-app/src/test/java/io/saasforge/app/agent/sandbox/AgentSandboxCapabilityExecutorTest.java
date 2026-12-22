package io.saasforge.app.agent.sandbox;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

class AgentSandboxCapabilityExecutorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final MetadataOwner METADATA_SCOPE = MetadataOwner.tenant(APP_ID, TENANT_ID);
    private static final AgentCapabilityRef CAPABILITY_REF =
            AgentCapabilityRef.of("tenant.sandbox.normalize", 1);
    private static final String HASH = "a".repeat(64);
    private static final String DIGEST = "sha256:" + "b".repeat(64);
    private static final Instant NOW = Instant.parse("2026-08-27T12:30:00Z");

    private final CapturingSandboxExecutionFacade facade = new CapturingSandboxExecutionFacade();
    private final AgentSandboxCapabilityExecutor executor = new AgentSandboxCapabilityExecutor(
            facade,
            OBJECT_MAPPER
    );

    @Test
    void supportsOnlySandboxToolCapabilitiesWithVersionedSandboxConfig() {
        assertThat(executor.supports(capabilityVersion(AgentCapabilityExecutionTarget.SANDBOX, sandboxInputSchema())))
                .isTrue();
        assertThat(executor.supports(capabilityVersion(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, sandboxInputSchema())))
                .isFalse();
        assertThat(executor.supports(capabilityVersion(
                AgentCapabilityExecutionTarget.SANDBOX,
                OBJECT_MAPPER.createObjectNode().put("type", "object")
        ))).isFalse();
    }

    @Test
    void executesSandboxCapabilityThroughFacadeWithTrustedUserAuthorityAndSafeResult() {
        facade.nextResult = new SandboxExecutionResult(
                SandboxExecutionResult.Status.SUCCEEDED,
                101L,
                102L,
                103L,
                0,
                Map.of(
                        "status", "EXITED",
                        "outputs", Map.of("workspace/result.json", "{\"normalized\":\"Acme\"}")
                ),
                List.of(new SandboxArtifactReference(
                        201L,
                        101L,
                        "OUTPUT",
                        new SandboxWorkspacePath("workspace/result.json"),
                        "agent-result",
                        "application/json",
                        21,
                        DIGEST
                )),
                Map.of("cpuMillis", 9L),
                null,
                false
        );

        CapabilityExecuted result = (CapabilityExecuted) executor.execute(command(
                capabilityVersion(AgentCapabilityExecutionTarget.SANDBOX, sandboxInputSchema())
        ));

        assertThat(result.toolCallId()).isEqualTo(3001L);
        assertThat(result.usage().amounts()).containsEntry(AgentBudgetUnit.TOOL_CALL, java.math.BigDecimal.ONE);
        assertThat(result.output().path("schemaVersion").asText())
                .isEqualTo(AgentSandboxCapabilityExecutor.RESULT_SCHEMA_VERSION);
        assertThat(result.output().path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(result.output().path("sandbox").path("sandboxId").asText()).isEqualTo("101");
        assertThat(result.output().path("sandbox").path("processId").asText()).isEqualTo("102");
        assertThat(result.output().path("sandbox").path("operationId").asText()).isEqualTo("103");
        assertThat(
                        result.output()
                                .path("safeOutput")
                                .path("outputs")
                                .path("workspace/result.json")
                                .asText())
                .isEqualTo("{\"normalized\":\"Acme\"}");
        assertThat(result.output().path("artifacts").get(0).path("artifactId").asText())
                .isEqualTo("201");
        assertThat(result.output().path("usage").path("cpuMillis").asText()).isEqualTo("9");

        ExecuteSandboxProcessCommand sandboxCommand = facade.commands.getFirst();
        assertThat(sandboxCommand.authority()).isInstanceOfSatisfying(
                SandboxExecutionAuthority.User.class,
                authority -> assertThat(authority.context()).isEqualTo(securityContext())
        );
        assertThat(sandboxCommand.ownerType()).isEqualTo(AgentSandboxCapabilityExecutor.OWNER_TYPE);
        assertThat(sandboxCommand.ownerRef()).isEqualTo("run:1001:tool:3001");
        assertThat(sandboxCommand.templateCode()).isEqualTo("agent-python");
        assertThat(sandboxCommand.templateVersion()).isEqualTo(2);
        assertThat(sandboxCommand.profileCode()).isEqualTo("agent-small");
        assertThat(sandboxCommand.profileVersion()).isEqualTo(3);
        assertThat(sandboxCommand.providerRouteCode()).isEqualTo("tenant-default");
        assertThat(sandboxCommand.providerRouteVersion()).isEqualTo(4);
        assertThat(sandboxCommand.resourceScopes()).isEqualTo(new io.saasforge.sandbox.core.scope.SandboxResourceScopes(
                io.saasforge.metadata.MetadataScope.GLOBAL,
                io.saasforge.metadata.MetadataScope.APP,
                io.saasforge.metadata.MetadataScope.APP));
        assertThat(sandboxCommand.process().executable()).isEqualTo("python3");
        assertThat(sandboxCommand.process().args())
                .containsExactly("runner.py", "workspace/request.json", "workspace/result.json");
        assertThat(sandboxCommand.process().environmentLiterals())
                .containsEntry("MODE", "normalize");
        assertThat(sandboxCommand.outputPaths()).containsExactly("workspace/result.json");
        assertThat(sandboxCommand.idempotencyKey())
                .startsWith("agent-tool:3001:");
        assertThat(sandboxCommand.idempotencyKey().length()).isLessThan(64);
        assertThat(sandboxCommand.toString()).doesNotContain("raw-client-name");

        var inputArtifact = sandboxCommand.inlineInputArtifacts().getFirst();
        assertThat(inputArtifact.targetPath().value()).isEqualTo("workspace/request.json");
        assertThat(inputArtifact.safeFilename()).isEqualTo("request.json");
        assertThat(inputArtifact.contentType()).isEqualTo("application/json");
        assertThat(inputArtifact.classification()).isEqualTo("AGENT_SANDBOX_TOOL_REQUEST");
        String requestJson = new String(inputArtifact.bytes(), StandardCharsets.UTF_8);
        assertThat(inputArtifact.digest()).startsWith("sha256:");
        assertThat(requestJson)
                .contains("\"schemaVersion\":\"saasforge-agent-sandbox-tool-request-v1\"");
        assertThat(requestJson).contains("\"tenantId\":\"11\"");
        assertThat(requestJson).contains("\"sourceAppId\":\"22\"");
        assertThat(requestJson).contains("\"runId\":\"1001\"");
        assertThat(requestJson).contains("\"toolCallId\":\"3001\"");
        assertThat(requestJson).contains("\"capabilityCode\":\"tenant.sandbox.normalize\"");
        assertThat(requestJson).contains("\"arguments\":{\"name\":\"raw-client-name\"}");
    }

    @Test
    void stopsWhenSandboxCannotConfirmTheSideEffectOutcome() {
        facade.nextResult = new SandboxExecutionResult(
                SandboxExecutionResult.Status.TIMED_OUT,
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

        assertThatThrownBy(
                        () ->
                                executor.execute(
                                        command(
                                                capabilityVersion(
                                                        AgentCapabilityExecutionTarget.SANDBOX,
                                                        sandboxInputSchema()))))
                .hasMessage("AGENT_TOOL_OUTCOME_UNKNOWN");
    }

    @Test
    void rejectsInvalidVersionedSandboxConfigWithoutThrowingOrLeakingDetails() {
        ObjectNode schema = OBJECT_MAPPER.createObjectNode().put("type", "object");
        schema.putObject(AgentSandboxCapabilityExecutor.CONFIG_EXTENSION)
                .putObject("template")
                .put("code", "missing-version");

        CapabilityDispatchResult result = executor.execute(command(capabilityVersion(
                AgentCapabilityExecutionTarget.SANDBOX,
                schema
        )));

        assertThat(result).isInstanceOfSatisfying(
                CapabilityRejected.class,
                rejected -> {
                    assertThat(rejected.policyCode())
                            .isEqualTo(AgentSandboxCapabilityExecutor.CONFIG_INVALID);
                    assertThat(rejected.safeMessage()).doesNotContain("missing-version");
                }
        );
        assertThat(facade.commands).isEmpty();
    }

    @Test
    void wrapsSandboxFacadeRuntimeFailureWithoutRawExceptionMessage() {
        facade.failure = new IllegalStateException("raw-secret-provider-payload");

        assertThatThrownBy(() -> executor.execute(command(capabilityVersion(
                AgentCapabilityExecutionTarget.SANDBOX,
                sandboxInputSchema()
        ))))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("agent sandbox capability execution failed")
                .hasMessageNotContaining("raw-secret-provider-payload");
    }

    private static CapabilityExecutionCommand command(AgentCapabilityVersion capabilityVersion) {
        return new CapabilityExecutionCommand(
                securityContext(),
                capabilityVersion,
                1001L,
                2001L,
                3001L,
                4001L,
                OBJECT_MAPPER.createObjectNode().put("name", "raw-client-name"),
                "tool-call:" + "c".repeat(64)
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            AgentCapabilityExecutionTarget executionTarget,
            JsonNode inputSchema
    ) {
        return new AgentCapabilityVersion(
                7001L,
                METADATA_SCOPE,
                6001L,
                CAPABILITY_REF,
                AgentCapabilityKind.TOOL,
                executionTarget,
                AgentCapabilityVersionStatus.ACTIVE,
                inputSchema,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("agent:tool:sandbox:execute"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent"),
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                AgentApprovalMode.SINGLE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                65_536L,
                null,
                HASH,
                501L,
                NOW,
                null,
                null,
                NOW,
                NOW,
                0L
        );
    }

    private static ObjectNode sandboxInputSchema() {
        ObjectNode schema = OBJECT_MAPPER.createObjectNode().put("type", "object");
        ObjectNode sandbox = schema.putObject(AgentSandboxCapabilityExecutor.CONFIG_EXTENSION);
        sandbox.putObject("template")
                .put("scope", "GLOBAL")
                .put("code", "agent-python")
                .put("version", 2);
        sandbox.putObject("profile")
                .put("scope", "APP")
                .put("code", "agent-small")
                .put("version", 3);
        sandbox.putObject("providerRoute")
                .put("scope", "APP")
                .put("code", "tenant-default")
                .put("version", 4);
        ObjectNode process = sandbox.putObject("process");
        process.put("executable", "python3");
        process.putArray("args")
                .add("runner.py")
                .add("workspace/request.json")
                .add("workspace/result.json");
        process.put("cwd", "workspace");
        process.putObject("environmentLiterals")
                .put("MODE", "normalize");
        process.putObject("limits")
                .put("cpuCount", 1)
                .put("memoryBytes", 512 * 1024 * 1024L)
                .put("outputBytes", 1024 * 1024L)
                .put("wallClockTimeoutMillis", 30_000L);
        sandbox.putObject("request")
                .put("path", "workspace/request.json")
                .put("contentType", "application/json")
                .put("classification", "AGENT_SANDBOX_TOOL_REQUEST");
        sandbox.putArray("outputPaths").add("workspace/result.json");
        sandbox.put("waitTimeoutMillis", 30_000L);
        return schema;
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(APP_ID, "platform", "Platform Console", 1L),
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("agent-user"),
                Set.of("agent:tool:sandbox:execute"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                9001L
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
}
