package io.saasforge.externalautomation.adapter.sandbox;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.externalautomation.autoconfigure.ExternalAutomationProperties;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.managedfunction.domain.InvocationMode;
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

class SandboxExternalAutomationInvocationAdapterTest {

    private static final String DIGEST = "sha256:" + "b".repeat(64);
    private static final Instant NOW = Instant.parse("2026-07-12T00:00:00Z");

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final CapturingSandboxExecutionFacade facade = new CapturingSandboxExecutionFacade();
    private final ExternalAutomationProperties.SandboxProperties properties = properties();
    private final SandboxExternalAutomationInvocationAdapter adapter =
            new SandboxExternalAutomationInvocationAdapter(facade, objectMapper, properties);

    @Test
    void executesRequestThroughPinnedSandboxProcessAndParsesResultEnvelope() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","result":{"outcome":"MFA_REQUIRED","summary":"customer MFA input required","site_code":"hk-cr","operation_code":"account.verify","operation_version":"v1","schema_version":"hk-cr.account.verify.v1","data":{},"artifacts":[{"kind":"screenshot","fileCode":"screen-1"}],"warnings":["captcha page"],"checkpoint":"opaque-checkpoint"}}
                """);

        ExternalAutomationInvocationOutcome outcome = adapter.invoke(job(20L), request("encrypted-lease"));

        assertThat(outcome).isInstanceOf(ExternalAutomationInvocationOutcome.Completed.class);
        ExternalAutomationInvocationOutcome.Completed completed = (ExternalAutomationInvocationOutcome.Completed) outcome;
        assertThat(completed.result().outcome()).isEqualTo(ExternalAutomationExecutionOutcome.MFA_REQUIRED);
        assertThat(completed.result().checkpoint()).isEqualTo("opaque-checkpoint");
        assertThat(completed.result().artifacts()).singleElement()
                .satisfies(artifact -> assertThat(artifact).containsEntry("fileCode", "screen-1"));

        ExecuteSandboxProcessCommand command = facade.commands.getFirst();
        assertThat(command.authority()).isInstanceOfSatisfying(
                SandboxExecutionAuthority.System.class,
                authority -> {
                    assertThat(authority.scope()).isEqualTo(new SandboxRuntimeScope(10L, 20L));
                    assertThat(authority.actorType()).isEqualTo("EXTERNAL_AUTOMATION");
                    assertThat(authority.actorId()).isNull();
                    assertThat(authority.executionReference()).isEqualTo("9001");
                }
        );
        assertThat(command.ownerType()).isEqualTo("EXTERNAL_AUTOMATION");
        assertThat(command.ownerRef()).isEqualTo("9001");
        assertThat(command.templateCode()).isEqualTo("external-automation-browser");
        assertThat(command.templateVersion()).isEqualTo(2);
        assertThat(command.profileCode()).isEqualTo("browser-small");
        assertThat(command.profileVersion()).isEqualTo(3);
        assertThat(command.providerRouteCode()).isEqualTo("browser-route");
        assertThat(command.providerRouteVersion()).isEqualTo(4);
        assertThat(command.process().executable()).isEqualTo("python3");
        assertThat(command.process().args())
                .containsExactly("runner.py", "workspace/request.json", "workspace/result.json");
        assertThat(command.process().cwd().value()).isEqualTo("workspace");
        assertThat(command.outputPaths()).containsExactly("workspace/result.json");
        assertThat(command.idempotencyKey()).startsWith("sha256:");
        assertThat(command.waitTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(command.toString()).doesNotContain("encrypted-lease");

        assertThat(command.inlineInputArtifacts()).singleElement().satisfies(input -> {
            assertThat(input.targetPath().value()).isEqualTo("workspace/request.json");
            assertThat(input.safeFilename()).isEqualTo("request.json");
            assertThat(input.contentType()).isEqualTo("application/json");
            assertThat(input.classification()).isEqualTo("EXTERNAL_AUTOMATION_REQUEST");
            assertThat(input.digest()).isEqualTo(digest(input.bytes()));
            String requestJson = new String(input.bytes(), StandardCharsets.UTF_8);
            assertThat(requestJson).contains("\"tenantId\":\"10\"");
            assertThat(requestJson).contains("\"sourceAppId\":\"20\"");
            assertThat(requestJson).contains("\"jobId\":\"9001\"");
            assertThat(requestJson).contains("\"attempt\":2");
            assertThat(requestJson).contains("\"credential_lease\":\"encrypted-lease\"");
        });
    }

    @Test
    void preservesCaptchaAndManualReviewOutcomesFromSandboxResult() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","result":{"outcome":"CAPTCHA_REQUIRED","summary":"captcha required","data":{},"artifacts":[],"warnings":[],"checkpoint":"captcha-checkpoint"}}
                """);

        ExternalAutomationInvocationOutcome captcha = adapter.invoke(job(20L), request("lease-a"));

        assertThat(captcha).isInstanceOfSatisfying(ExternalAutomationInvocationOutcome.Completed.class,
                completed -> assertThat(completed.result().outcome())
                        .isEqualTo(ExternalAutomationExecutionOutcome.CAPTCHA_REQUIRED));

        facade.nextResult = successResult("""
                {"schemaVersion":"v1","result":{"outcome":"MANUAL_REQUIRED","summary":"manual review required","data":{},"artifacts":[],"warnings":[],"checkpoint":"manual-checkpoint"}}
                """);

        ExternalAutomationInvocationOutcome manual = adapter.invoke(job(20L), request("lease-b"));

        assertThat(manual).isInstanceOfSatisfying(ExternalAutomationInvocationOutcome.Completed.class,
                completed -> assertThat(completed.result().outcome())
                        .isEqualTo(ExternalAutomationExecutionOutcome.MANUAL_REQUIRED));
    }

    @Test
    void rejectsMalformedOrUnknownResultEnvelopeWithoutLeakingOutput() {
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","result":{"outcome":"SUCCEEDED","summary":"ok","data":{},"artifacts":[],"warnings":[]},"debug":"raw-secret-result"}
                """);

        assertThatThrownBy(() -> adapter.invoke(job(20L), request("lease")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sandbox external automation result is invalid")
                .hasMessageNotContaining("raw-secret-result");
    }

    @Test
    void mapsNonzeroTimeoutAndUnknownToSynchronousAcceptanceUnknown() {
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

        ExternalAutomationInvocationOutcome failed = adapter.invoke(job(20L), request("lease"));

        assertThat(failed).isEqualTo(new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                "sandbox external automation process failed",
                InvocationMode.SYNC
        ));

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

        ExternalAutomationInvocationOutcome unknown = adapter.invoke(job(20L), request("lease"));

        assertThat(unknown).isEqualTo(new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                "Sandbox process wait result is unknown",
                InvocationMode.SYNC
        ));
    }

    @Test
    void sourceAppSpecificBindingAndIdempotencyPreventCrossAppReuse() {
        properties.getAppBindings().put("20", binding("browser-small", 3, "browser-route", 4));
        properties.getAppBindings().put("21", binding("browser-large", 5, "browser-route-large", 6));
        facade.nextResult = successResult("""
                {"schemaVersion":"v1","result":{"outcome":"SUCCEEDED","summary":"ok","data":{},"artifacts":[],"warnings":[]}}
                """);

        adapter.invoke(job(20L), request("lease"));
        adapter.invoke(job(21L), request("lease"));

        assertThat(facade.commands).hasSize(2);
        assertThat(facade.commands.get(0).profileCode()).isEqualTo("browser-small");
        assertThat(facade.commands.get(0).profileVersion()).isEqualTo(3);
        assertThat(facade.commands.get(0).providerRouteCode()).isEqualTo("browser-route");
        assertThat(facade.commands.get(0).providerRouteVersion()).isEqualTo(4);
        assertThat(facade.commands.get(1).profileCode()).isEqualTo("browser-large");
        assertThat(facade.commands.get(1).profileVersion()).isEqualTo(5);
        assertThat(facade.commands.get(1).providerRouteCode()).isEqualTo("browser-route-large");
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
                        1001L,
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

    private static ExternalAutomationExecutionRequest request(String credentialLease) {
        return ExternalAutomationExecutionRequest.verifyAccount("9001", "hk-cr", "2001", io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1), credentialLease, "nonce-1");
    }

    private static AsyncJob job(Long sourceAppId) {
        return AsyncJob.rehydrate(
                10L,
                sourceAppId,
                9001L,
                AsyncJobRequester.system(),
                "external-collection",
                "external-collection",
                "biz-1",
                Map.of(),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                NOW.plus(Duration.ofMinutes(20)),
                "trace-1",
                NOW.minusSeconds(1),
                List.of(),
                AsyncJobStatus.RUNNING,
                2,
                0,
                "",
                Map.of(),
                null,
                NOW,
                NOW,
                null,
                NOW,
                1
        );
    }

    private static ExternalAutomationProperties.SandboxProperties properties() {
        ExternalAutomationProperties.SandboxProperties properties =
                new ExternalAutomationProperties.SandboxProperties();
        properties.setTemplateCode("external-automation-browser");
        properties.setTemplateVersion(2);
        properties.setProfileCode("browser-small");
        properties.setProfileVersion(3);
        properties.setProviderRouteCode("browser-route");
        properties.setProviderRouteVersion(4);
        properties.setExecutable("python3");
        properties.setArgs(List.of("runner.py", "workspace/request.json", "workspace/result.json"));
        properties.setCwd("workspace");
        properties.setRequestPath("workspace/request.json");
        properties.setResultPath("workspace/result.json");
        properties.setSandboxTtl(Duration.ofMinutes(10));
        properties.setWaitTimeout(Duration.ofSeconds(30));
        properties.setMaxResultBytes(4096);
        return properties;
    }

    private static ExternalAutomationProperties.SandboxProperties.Binding binding(
            String profileCode,
            int profileVersion,
            String providerRouteCode,
            int providerRouteVersion
    ) {
        ExternalAutomationProperties.SandboxProperties.Binding binding =
                new ExternalAutomationProperties.SandboxProperties.Binding();
        binding.setProfileCode(profileCode);
        binding.setProfileVersion(profileVersion);
        binding.setProviderRouteCode(providerRouteCode);
        binding.setProviderRouteVersion(providerRouteVersion);
        return binding;
    }

    private static String digest(byte[] bytes) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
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
}
