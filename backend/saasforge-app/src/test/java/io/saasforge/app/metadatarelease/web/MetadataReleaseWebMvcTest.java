package io.saasforge.app.metadatarelease.web;


import io.saasforge.app.metadatarelease.config.MetadataReleaseProperties;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleaseActivationContextService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.ReleaseTargetIdentityConflictException;
import io.saasforge.metadatarelease.core.ReleaseTargetRejectedException;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository.InstallationRecord;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.BundleHistoryRecord;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.Receipt;
import io.saasforge.metadatarelease.port.ReleaseTransportPort.TargetIdentity;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                MetadataReleaseController.class,
                ReleaseResourceCatalogController.class,
                MetadataReleaseReceiverController.class
        },
        properties = {
                "saasforge.auth.token-secret=metadata-release-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m",
                "saasforge.env=target-test",
                "saasforge.metadata-release.max-bundle-bytes=1048576"
        })
@Import(MetadataReleaseWebMapper.class)
@EnableConfigurationProperties(MetadataReleaseProperties.class)
class MetadataReleaseWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private ReleasePromotionService promotions;
    @MockitoBean private io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService catalogs;

    @MockitoBean
    private ReleasePreflightService preflights;

    @MockitoBean
    private ReleaseActivationContextService activationContexts;

    @MockitoBean
    private EnvironmentBindingService bindings;

    @MockitoBean
    private AsyncJobService jobs;

    @Test
    void installsAnExactLongPlanWithoutLosingPrecisionOrTrustedExecutionScope() throws Exception {
        var job = mock(io.saasforge.asynctask.core.AsyncJob.class);
        when(job.jobId()).thenReturn(801L);
        when(job.status()).thenReturn(io.saasforge.asynctask.core.AsyncJobStatus.PENDING);
        when(jobs.submitOrGet(any(), any())).thenReturn(job);

        mockMvc.perform(post("/api/v1/metadata-releases/installations/701/install")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"planRevision":"9223372036854775807","idempotencyKey":"current-install"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").isString())
                .andExpect(jsonPath("$.data.jobId").value("801"));

        var submitted = ArgumentCaptor.forClass(io.saasforge.asynctask.core.SubmitAsyncJobCommand.class);
        var requester = ArgumentCaptor.forClass(io.saasforge.asynctask.core.AsyncJobRequester.class);
        verify(jobs).submitOrGet(submitted.capture(), requester.capture());
        assertThat(submitted.getValue().tenantId()).isEqualTo(1L);
        assertThat(submitted.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(submitted.getValue().bizId()).isEqualTo("701");
        assertThat(submitted.getValue().payload()).containsEntry("planRevision", "9223372036854775807");
        assertThat(submitted.getValue().payload().get("requesterSessionId")).isInstanceOf(String.class);
        assertThat(requester.getValue().actorType()).isEqualTo(io.saasforge.security.PrincipalType.SYS_USER);
        assertThat(requester.getValue().actorId()).isEqualTo(1001L);
    }

    @Test
    void rejectsNumericNoncanonicalAndOverflowPlanRevisionsBeforeSubmittingWork() throws Exception {
        for (String revision : List.of("4", "4.5", "\"04\"", "\"9223372036854775808\"")) {
            mockMvc.perform(post("/api/v1/metadata-releases/installations/701/install")
                            .header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"planRevision\":" + revision + ",\"idempotencyKey\":\"invalid-install\"}"))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(jobs);
    }

    @Test void returnsCurrentRegisteredNativeTypeCatalog() throws Exception {
        var descriptor = new io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor("WORKFLOW_TEMPLATE", "WORKFLOW_TEMPLATE", Set.of("APP"), 2,
                "workflow-v2", io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
        when(catalogs.types(any())).thenReturn(List.of(descriptor));
        mockMvc.perform(get("/api/v1/metadata-releases/resource-types").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].resourceType").value("WORKFLOW_TEMPLATE"))
                .andExpect(jsonPath("$.data[0].preparationMode").value("NATIVE_CANDIDATE"));
    }

    @Test void anonymousCallerCannotReadNativeTypeCatalog() throws Exception {
        mockMvc.perform(get("/api/v1/metadata-releases/resource-types")).andExpect(status().isUnauthorized());
        verifyNoInteractions(promotions);
    }

    @Test void apiKeyReceiverCannotEnumerateSourceTypesOrVersions() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/metadata-releases/resource-types").header("Authorization", "ApiKey receiver-key"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/metadata-releases/resources/AGENT_CAPABILITY/tool/versions")
                        .param("metadataScope", "APP").header("Authorization", "ApiKey receiver-key"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(catalogs);
    }

    @Test void sourceCatalogRejectsClientOwnerAndActorOverrides() throws Exception {
        for (String field : List.of("appId", "tenantId", "sourceAppId", "createdBy", "actorId")) {
            mockMvc.perform(get("/api/v1/metadata-releases/resources").header("Authorization", bearer())
                            .param("resourceType", "WORKFLOW_TEMPLATE").param("metadataScope", "TENANT").param(field, "2"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/v1/metadata-releases/resources/WORKFLOW_TEMPLATE/flow/versions")
                        .header("Authorization", bearer()).param("metadataScope", "APP").param("tenantId", "2"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/metadata-releases/resource-types").header("Authorization", bearer()).param("appId", "2"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(catalogs);
    }

    @Test void sourceResourcesReturnExactStringIdsAndTrustedOwnerFacts() throws Exception {
        when(catalogs.resources(any(), eq("WORKFLOW_TEMPLATE"), eq(io.saasforge.metadata.MetadataScope.TENANT), eq("flow"), any()))
                .thenReturn(io.saasforge.app.web.page.PageResult.of(List.of(
                        new io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService.Resource("910000000000000001", "flow", "Flow", io.saasforge.metadata.MetadataScope.TENANT, "admin")), 1,
                        io.saasforge.app.web.page.PageRequest.of(1, 20)));
        mockMvc.perform(get("/api/v1/metadata-releases/resources").header("Authorization", bearer())
                        .param("resourceType", "WORKFLOW_TEMPLATE").param("metadataScope", "TENANT").param("keyword", "flow"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("910000000000000001"))
                .andExpect(jsonPath("$.data.items[0].metadataScope").value("TENANT")).andExpect(jsonPath("$.data.items[0].tenantCode").value("admin"));
    }

    @Test
    void authorizedBindingCandidatesExposeTypedStringIdsAndNativePagePosition() throws Exception {
        when(bindings.candidates(any(), eq(601L), eq("tenant:source"), any())).thenReturn(
                new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.BindingCandidatePage(List.of(
                        new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.BindingCandidate(
                                new io.saasforge.metadatarelease.core.model.BindingValue.Tenant(9007199254740993L),
                                "Target", "grant:2")), 20));
        mockMvc.perform(get("/api/v1/metadata-releases/installations/601/binding-candidates")
                        .header("Authorization", bearer()).param("logicalKey", "tenant:source"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].value.kind").value("TENANT"))
                .andExpect(jsonPath("$.data.items[0].value.tenantId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.nextOffset").value(20));
    }

    @Test
    void manualOriginRegistrationHasNoHttpEndpoint() throws Exception {
        mockMvc.perform(post("/api/v1/metadata-releases/origins")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originCode\":\"manual\",\"originDomain\":\"reporting\",\"displayName\":\"Manual\",\"servicePrincipalId\":\"31\"}"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(promotions);
    }

    @Test
    void listsSavedBundlesForLaterPush() throws Exception {
        ArtifactRef root = new ArtifactRef(
                new ArtifactKey("REPORT_VERSION", "APP", "platform", null, "sales"),
                "dev", "v2", "a".repeat(64));
        when(promotions.bundleHistory(any(), eq(20), eq(null))).thenReturn(
                new ReleasePromotionService.BundleHistoryPage(List.of(new BundleHistoryRecord(
                        2102946655291572226L, List.of(root), "b".repeat(64), 3,
                        Instant.parse("2026-09-24T02:22:08Z"), 0L, 0L)), null));
        mockMvc.perform(get("/api/v1/metadata-releases/bundles")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].bundleId").value("2102946655291572226"))
                .andExpect(jsonPath("$.data.items[0].roots[0].key.resourceCode").value("sales"))
                .andExpect(jsonPath("$.data.items[0].pushCount").value("0"));
    }

    @Test
    void validatesReleaseListPaginationAndForwardsRequestedPage() throws Exception {
        when(promotions.targetPage(any(), eq(2), eq(10))).thenReturn(
                new ReleasePromotionService.TargetPage(List.of(), 11L));
        mockMvc.perform(get("/api/v1/metadata-releases/targets")
                        .param("pageNo", "2").param("pageSize", "10")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(10))
                .andExpect(jsonPath("$.data.hasNext").value(false));

        mockMvc.perform(get("/api/v1/metadata-releases/installations")
                        .param("pageNo", "0")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/metadata-releases/targets")
                        .param("pageSize", "101")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @CsvSource({"RECEIVED,NOT_INSTALLED,false", "READY,FORMAL_APPLIED,false", "READY,PENDING_APPLICATION,true"})
    void installationDetailsExposeActualBundleRootsAndCurrentPublicationState(InstallationState state,
            io.saasforge.metadatarelease.core.model.PublicationStatus publication, boolean pendingRevision) throws Exception {
        Long installationId = 9007199254740993L;
        var installation = new InstallationRecord(installationId, 1L, 9007199254740995L, state,
                4L, "a".repeat(64), "b".repeat(64), "c".repeat(64), 5L, 1L);
        var workflow = new ArtifactRef(new ArtifactKey("WORKFLOW_TEMPLATE", "TENANT", "source-app", "tenant-a", "approval-flow"),
                "source", "7", "d".repeat(64));
        var agent = new ArtifactRef(new ArtifactKey("AGENT_RELEASE", "APP", "source-app", null, "assistant"),
                "source", "12", "e".repeat(64));
        var roots = List.of(workflow, agent);
        // Both queries expose the same actual installation; only the complete context has its persisted bundle/publication facts.
        when(preflights.installation(any(), eq(installationId))).thenReturn(installation);
        when(activationContexts.get(any(), eq(installationId))).thenReturn(new ReleaseActivationContextService.ActivationContext(
                installation, roots, List.of(), List.of(), publication == io.saasforge.metadatarelease.core.model.PublicationStatus.FORMAL_APPLIED,
                new io.saasforge.metadatarelease.port.ReleaseInstallationRepository.PublicationSummary(roots, publication, pendingRevision)));
        mockMvc.perform(get("/api/v1/metadata-releases/installations/" + installationId).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.installationId").value(installationId.toString()))
                .andExpect(jsonPath("$.data.bundleId").value("9007199254740995"))
                .andExpect(jsonPath("$.data.state").value(state.name()))
                .andExpect(jsonPath("$.data.roots.length()").value(2))
                .andExpect(jsonPath("$.data.roots[0].resourceType").value(workflow.key().resourceType()))
                .andExpect(jsonPath("$.data.roots[0].resourceCode").value(workflow.key().resourceCode()))
                .andExpect(jsonPath("$.data.roots[0].originDomain").value(workflow.originDomain()))
                .andExpect(jsonPath("$.data.roots[0].version").value(workflow.version()))
                .andExpect(jsonPath("$.data.roots[1].resourceType").value(agent.key().resourceType()))
                .andExpect(jsonPath("$.data.roots[1].resourceCode").value(agent.key().resourceCode()))
                .andExpect(jsonPath("$.data.roots[1].version").value(agent.version()))
                .andExpect(jsonPath("$.data.publicationStatus").value(publication.name()))
                .andExpect(jsonPath("$.data.pendingPublicationRevision").value(pendingRevision));
    }

    @Test
    void installationDetailsRequireReadBeforeLoadingPublicationContext() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/metadata-releases/installations/701").header("Authorization", bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(activationContexts, preflights);
    }

    @Test
    void installationContextUsesStringIdsAndRequiresInstallationRead() throws Exception {
        InstallationRecord installation = new InstallationRecord(
                701L, 1L, 703L, InstallationState.READY,
                4L, "a".repeat(64), "b".repeat(64), "c".repeat(64), 5L, 1L);
        ArtifactRef root = new ArtifactRef(
                new ArtifactKey("REPORT_VERSION", "APP", "platform", null, "sales"),
                "dev", "v2", "d".repeat(64));
        when(activationContexts.get(any(), eq(701L))).thenReturn(
                new ReleaseActivationContextService.ActivationContext(
                        installation, List.of(root),
                        List.of(new ReleaseActivationContextService.EnvironmentDependency(
                                "configuration:" + "e".repeat(64), "EXCHANGE_DATA_SOURCE", "finance-db")),
                        List.of(preparedReportRoute(root)), false,
                        new io.saasforge.metadatarelease.port.ReleaseInstallationRepository.PublicationSummary(List.of(root),
                                io.saasforge.metadatarelease.core.model.PublicationStatus.PENDING_ACTIVATION, false)));

        mockMvc.perform(get("/api/v1/metadata-releases/installations/701/activation-context")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.installation.installationId").value("701"))
                .andExpect(jsonPath("$.data.releaseCompleted").value(false))
                .andExpect(jsonPath("$.data.roots[0].version").value("v2"))
                .andExpect(jsonPath("$.data.environmentRequirements[0].logicalKey").value("configuration:" + "e".repeat(64)))
                .andExpect(jsonPath("$.data.environmentRequirements[0].kind").value("EXCHANGE_DATA_SOURCE"))
                .andExpect(jsonPath("$.data.environmentRequirements[0].sourceResourceCode").value("finance-db"))
                .andExpect(jsonPath("$.data.environmentRequirements[0].contractJson").doesNotExist())
                .andExpect(jsonPath("$.data.routes[0].identity.scope").value("APP"))
                .andExpect(jsonPath("$.data.routes[0].identity.appId").value("1"))
                .andExpect(jsonPath("$.data.routes[0].candidate.origin").value("PREPARED"))
                .andExpect(jsonPath("$.data.routes[0].candidate.version").value("902"))
                .andExpect(jsonPath("$.data.routes[0].candidate.preparation.installationId").value("701"))
                .andExpect(jsonPath("$.data.routes[0].candidate.preparation.candidate.versionId").value("902"));

        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get("/api/v1/metadata-releases/installations/701/activation-context")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    void listsRegisteredTargetsAndReadsInstallationAndBindingsWithoutMutation() throws Exception {
        var root = new ArtifactRef(new ArtifactKey("WORKFLOW_TEMPLATE", "APP", "source-app", null, "approval-flow"),
                "source", "7", "d".repeat(64));
        var installation = new InstallationRecord(701L, 1L, 703L, InstallationState.BINDING_REQUIRED,
                4L, "a".repeat(64), "b".repeat(64), "c".repeat(64), 5L, 1L);
        var summary = new io.saasforge.metadatarelease.port.ReleaseInstallationRepository.PublicationSummary(List.of(root),
                io.saasforge.metadatarelease.core.model.PublicationStatus.NOT_INSTALLED, false);
        when(activationContexts.get(any(), eq(701L))).thenReturn(new ReleaseActivationContextService.ActivationContext(
                installation, List.of(root), List.of(), List.of(), false, summary));
        when(promotions.targetPage(any(), eq(1), eq(20))).thenReturn(new ReleasePromotionService.TargetPage(List.of(new TargetRecord(
                601L, 1L, "test-target", "target-test", "platform",
                URI.create("https://target.example.test"), "ACTIVE", 2L)), 1L));
        when(activationContexts.installationPage(any(), eq(1), eq(20))).thenReturn(new ReleaseActivationContextService.InstallationPage(List.of(new InstallationRecord(
                701L, 1L, 703L, InstallationState.BINDING_REQUIRED,
                4L, "a".repeat(64), "b".repeat(64), "c".repeat(64), 5L, 1L)), 1L, java.util.Map.of(
                    701L, new io.saasforge.metadatarelease.port.ReleaseInstallationRepository.PublicationSummary(
                        List.of(root), io.saasforge.metadatarelease.core.model.PublicationStatus.NOT_INSTALLED, false))));
        when(preflights.installation(any(), eq(701L))).thenReturn(new InstallationRecord(
                701L, 1L, 703L, InstallationState.BINDING_REQUIRED,
                4L, "a".repeat(64), "b".repeat(64), "c".repeat(64), 5L, 1L));
        when(bindings.bindings(any(), eq(701L))).thenReturn(List.of(new BindingSnapshot(711L, 3L, "warehouse", new io.saasforge.metadatarelease.core.model.ResolvedBinding(new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(721L, Long.valueOf("731")), "731", "d".repeat(64)), "d".repeat(64))));
        mockMvc.perform(get("/api/v1/metadata-releases/targets")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].targetId").value("601"))
                .andExpect(jsonPath("$.data.total").value("1"))
                .andExpect(jsonPath("$.data.items[0].credentialReference").doesNotExist());
        mockMvc.perform(get("/api/v1/metadata-releases/installations")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].installationId").value("701"))
                .andExpect(jsonPath("$.data.items[0].state").value("BINDING_REQUIRED"))
                .andExpect(jsonPath("$.data.items[0].publicationStatus").value("NOT_INSTALLED"))
                .andExpect(jsonPath("$.data.items[0].pendingPublicationRevision").value(false))
                .andExpect(jsonPath("$.data.items[0].roots").isArray());
        mockMvc.perform(get("/api/v1/metadata-releases/installations/701")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planRevision").isString())
                .andExpect(jsonPath("$.data.planRevision").value("4"));
        mockMvc.perform(get("/api/v1/metadata-releases/installations/701/bindings")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].bindingId").value("711"))
                .andExpect(jsonPath("$.data[0].revision").isString())
                .andExpect(jsonPath("$.data[0].revision").value("3"))
                .andExpect(jsonPath("$.data[0].value.versionId").value("721"))
                .andExpect(jsonPath("$.data[0].value.configRevisionId").value("731"));
        verifyNoInteractions(jobs);
    }

    @Test
    void receiverIdentifiesItsOwnEnvironmentThroughApiKey() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        when(promotions.receiverIdentity(any())).thenReturn(
                new TargetIdentity("target-test", "platform"));

        mockMvc.perform(get("/api/v1/metadata-releases/receiver/identity")
                        .header("Authorization", "ApiKey receiver-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.targetEnvironmentId").value("target-test"))
                .andExpect(jsonPath("$.data.targetAppCode").value("platform"));

        mockMvc.perform(get("/api/v1/metadata-releases/receiver/identity")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden());
    }

    @Test
    void targetRegistrationDoesNotAcceptUserSuppliedEnvironmentId() throws Exception {
        mockMvc.perform(post("/api/v1/metadata-releases/targets")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetCode":"target-test","targetEnvironmentId":"forged",
                                 "targetAppCode":"platform",
                                 "serviceBaseUrl":"https://target.example.test",
                                 "apiKey":"secret-api-key"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void targetRegistrationRejectsAnUnscopedReference() throws Exception {
        mockMvc.perform(post("/api/v1/metadata-releases/targets")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetCode":"target-test","targetAppCode":"platform",
                                 "serviceBaseUrl":"https://target.example.test",
                                 "credentialReference":"receiver-key-ref"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void targetRegistrationAcceptsOnlyAnExactAppVaultSelection() throws Exception {
        URI targetUrl = URI.create("https://target.example.test");
        when(promotions.createTarget(any(), eq("target-test"), eq("remote-test"),
                eq(targetUrl), eq(901L))).thenReturn(new TargetRecord(
                601L, 1L, "target-test", "remote-test", "platform", targetUrl, "ACTIVE", 0L));

        mockMvc.perform(post("/api/v1/metadata-releases/targets")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetCode":"target-test","targetEnvironmentId":"remote-test",
                                 "serviceBaseUrl":"https://target.example.test","credentialId":"901"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.targetAppCode").value("platform"))
                .andExpect(jsonPath("$.data.credentialId").doesNotExist())
                .andExpect(jsonPath("$.data.apiKey").doesNotExist());
    }

    @Test
    void rejectsCallerSuppliedTargetAppAndRawKey() throws Exception {
        for (String additional : List.of(",\"targetAppCode\":\"platform\"", ",\"apiKey\":\"secret-api-key\"")) {
            mockMvc.perform(post("/api/v1/metadata-releases/targets")
                            .header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"targetCode":"target-test","targetEnvironmentId":"remote-test",
                                     "serviceBaseUrl":"https://target.example.test","credentialId":"901"%s}
                                    """.formatted(additional)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void duplicateTargetCodeReturnsActionableConflictWithoutCredentials() throws Exception {
        when(promotions.createTarget(any(), eq("target-test"), eq("remote-test"), any(), any()))
                .thenThrow(new ApplicationException(ErrorType.CONFLICT,
                        "METADATA_RELEASE_TARGET_CODE_EXISTS", "目标代码已存在，请使用其他代码或管理已有目标"));

        mockMvc.perform(post("/api/v1/metadata-releases/targets")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetCode":"target-test","targetEnvironmentId":"remote-test",
                                 "serviceBaseUrl":"https://target.example.test","credentialId":"901"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("METADATA_RELEASE_TARGET_CODE_EXISTS"))
                .andExpect(jsonPath("$.message").value("目标代码已存在，请使用其他代码或管理已有目标"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void targetApiKeyCanBeReplacedWithoutEchoingIt() throws Exception {
        when(promotions.replaceTargetCredential(any(), eq(601L), eq(0L), eq(902L)))
                .thenReturn(new TargetRecord(601L, 1L, "target-test", "target-test", "platform",
                        URI.create("https://target.example.test"), "ACTIVE", 1L));

        mockMvc.perform(put("/api/v1/metadata-releases/targets/601/credential")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":\"902\",\"expectedVersion\":\"0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credentialMode").doesNotExist())
                .andExpect(jsonPath("$.data.versionNo").isString())
                .andExpect(jsonPath("$.data.versionNo").value("1"))
                .andExpect(jsonPath("$.data.apiKey").doesNotExist());
    }

    @Test
    void changedTargetEnvironmentReturnsActionableConflictWithoutEchoingApiKey() throws Exception {
        when(promotions.replaceTargetCredential(any(), eq(601L), eq(0L), eq(903L)))
                .thenThrow(ReleaseTargetIdentityConflictException.environmentMismatch());

        mockMvc.perform(put("/api/v1/metadata-releases/targets/601/credential")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":\"903\",\"expectedVersion\":\"0\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("METADATA_RELEASE_TARGET_ENVIRONMENT_MISMATCH"))
                .andExpect(jsonPath("$.message").value("目标服务环境与登记记录不一致，请检查目标地址"))
                .andExpect(jsonPath("$.data.apiKey").doesNotExist());
    }

    @Test
    void pushReturnsTargetRejectionGuidanceInsteadOfInternalServerError() throws Exception {
        when(promotions.push(any(), eq(501L), eq(601L), eq("transfer-origin")))
                .thenThrow(ReleaseTargetRejectedException.fromResponse(
                        400, "BAD_REQUEST", "METADATA_RELEASE_PERMISSION_DENIED",
                        "2442b4c1fb28026cf03f128e7f09780b"));

        mockMvc.perform(post("/api/v1/metadata-releases/bundles/501/push")
                        .header("Authorization", bearer())
                        .header("Idempotency-Key", "transfer-origin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetId\":\"601\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("METADATA_RELEASE_TARGET_REJECTED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("API Key")))
                .andExpect(jsonPath("$.details.targetHttpStatus").value(400))
                .andExpect(jsonPath("$.details.targetErrorCode").value("METADATA_RELEASE_PERMISSION_DENIED"))
                .andExpect(jsonPath("$.details.targetTraceId").value("2442b4c1fb28026cf03f128e7f09780b"));
    }

    @Test
    void receiverAcceptsOnlyApiKeyAndReturnsStringInstallationId() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        when(promotions.receive(any(), any(), eq("transfer-1")))
                .thenReturn(new Receipt("target-test", 701L, InstallationState.RECEIVED,
                        new io.saasforge.metadatarelease.port.ReleaseTransportPort.ReceiptProof(
                                "app-one", "transfer-1", bundle().bundleDigest())));

        mockMvc.perform(post("/api/v1/metadata-releases/receiver/v2/bundles")
                        .header("X-Metadata-Release-Protocol", "2.1")
                        .header("X-Metadata-Release-Environment", "dGFyZ2V0LXRlc3Q")
                        .header("X-Metadata-Release-App", "YXBwLW9uZQ")
                        .header("Authorization", "ApiKey receiver-key")
                        .header("Idempotency-Key", "transfer-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(bundle())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.targetEnvironmentId").value("target-test"))
                .andExpect(jsonPath("$.data.installationId").value("701"))
                .andExpect(jsonPath("$.data.state").value("RECEIVED"));

        mockMvc.perform(get("/api/v1/metadata-releases/receiver/receipts/transfer-1")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @ParameterizedTest
    @CsvSource({
            "2,target-test,app-one,METADATA_RELEASE_RECEIVER_PROTOCOL_UNSUPPORTED",
            "2.1,dGFyZ2V0LXRlc3Q=,YXBwLW9uZQ,METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH",
            "2.1,dGFyZ2V0LXRlc3Q,YXBwLW9uZQ==,METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH"
    })
    void receiverRequiresTheCanonicalDestinationBeforeReadingTheBundle(
            String version, String environment, String app, String error) throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post("/api/v1/metadata-releases/receiver/v2/bundles")
                        .header("X-Metadata-Release-Protocol", version)
                        .header("X-Metadata-Release-Environment", environment)
                        .header("X-Metadata-Release-App", app)
                        .header("Authorization", "ApiKey receiver-key")
                        .header("Idempotency-Key", "guard-before-body")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("invalid JSON"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(error));
        verifyNoInteractions(promotions);
    }

    @Test
    void apiKeyCannotModifyEnvironmentBinding() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());

        mockMvc.perform(post("/api/v1/metadata-releases/installations/701/bindings")
                        .header("Authorization", "ApiKey receiver-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "logicalKey":"warehouse",
                                  "value":{"kind":"EXCHANGE_DATA_SOURCE","versionId":"81","configRevisionId":"91"},
                                  "expectedRevision":"0"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(bindings);
    }

    @Test
    void rejectsForgedScopeActorUnknownFieldsAndNumericLongIds() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        byte[] valid = objectMapper.writeValueAsBytes(bundle());
        String forged = new String(valid, java.nio.charset.StandardCharsets.UTF_8)
                .replaceFirst("\\{", "{\"actorId\":\"999\",");

        mockMvc.perform(post("/api/v1/metadata-releases/receiver/v2/bundles")
                        .header("X-Metadata-Release-Protocol", "2.1")
                        .header("X-Metadata-Release-Environment", "dGFyZ2V0LXRlc3Q")
                        .header("X-Metadata-Release-App", "YXBwLW9uZQ")
                        .header("Authorization", "ApiKey receiver-key")
                        .header("Idempotency-Key", "transfer-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forged))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        mockMvc.perform(post("/api/v1/metadata-releases/bundles")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"appId":"1","roots":[{
                                  "resourceType":"REPORT_VERSION",
                                  "metadataScope":"APP",
                                  "appCode":"platform",
                                  "resourceCode":"sales",
                                  "localVersionId":"11",
                                  "originDomain":"dev"
                                }]}
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/metadata-releases/bundles")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roots":[{
                                  "resourceType":"REPORT_VERSION",
                                  "metadataScope":"APP",
                                  "appCode":"platform",
                                  "resourceCode":"sales",
                                  "localVersionId":11,
                                  "originDomain":"dev"
                                }]}
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(promotions);
    }

    private static ReleaseActivationContextService.RouteTarget preparedReportRoute(ArtifactRef source) {
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, 1L, null);
        var candidate = new io.saasforge.metadatarelease.core.model.NativeCandidateRef(
                901L, 701L, 4L, source, owner, source.portableDigest(), 801L, 902L,
                new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(0L), "f".repeat(64));
        var preparation = new io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference(
                901L, 701L, 4L, source, owner, source.portableDigest(),
                io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE, candidate);
        return new ReleaseActivationContextService.RouteTarget(
                new io.saasforge.metadatachange.core.MetadataIdentity(
                        io.saasforge.metadata.MetadataScope.APP, 1L, null, "REPORT_VERSION", "sales"),
                new io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference(
                        io.saasforge.metadatarelease.core.routing.RouteModels.Origin.PREPARED, "902", preparation));
    }

    private ReleaseBundle bundle() {
        PortableArtifactJson json = new PortableArtifactJson();
        ArtifactKey key = new ArtifactKey("REPORT_VERSION", "APP", "platform", null, "sales");
        String payload = json.canonicalJson(Map.of("code", "sales"));
        String digest = json.artifactDigest(
                key, "dev", "1", 1, payload, List.of(), List.of(), List.of(), java.util.List.of());
        PortableArtifact artifact = new PortableArtifact(
                new ArtifactRef(key, "dev", "1", digest), 1, payload,
                List.of(), List.of(), List.of(), java.util.List.of());
        List<ArtifactRef> roots = List.of(artifact.ref());
        String originKey = json.digestValue(roots);
        List<PortableArtifact> artifacts = List.of(artifact);
        return new ReleaseBundle(2, originKey, roots, artifacts,
                json.digestValue(Map.of(
                        "schemaVersion", 2,
                        "originBundleKey", originKey,
                        "roots", roots,
                        "artifacts", artifacts)));
    }
}
