package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ImportAutoConfiguration(AgentCapabilityInstallationAutoConfiguration.class)
@Import(AgentCapabilityOwnedApplicationPostgresTest.ResourceFixture.class)
class AgentCapabilityOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentCapabilityInstallationService service;
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityRepository definitions;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.iam.application.IamPermissionBindingCatalog permissionCatalog;
    @Autowired io.saasforge.agent.port.metadata.AgentMcpConnectionRepository mcpConnections;
    @Autowired io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority;
    @Autowired io.saasforge.metadata.installation.NativeInstallationJournal journal;
    @Autowired io.saasforge.agent.port.metadata.AgentPublicationSelectionPort withdrawals;
    @Autowired Clock clock;
    @Autowired io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService catalog;
    static Stream<NativeMetadataOwner> owners() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP, 1L, null), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 1L));
    }
    @ParameterizedTest @MethodSource("owners")
    void nativePublicationExactSourceAndNoneRestorePreserveRealHistory(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var before = service.inspect(original, owner, definition.code());
        var lockedHead = transactions.execute(status -> service.lockHead(original, owner, definition.code()));
        assertThat(lockedHead).isEqualTo(before);
        long count = jdbc.queryForObject("select count(*) from agent_capability_version", Long.class);
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        assertThat(jdbc.queryForObject("select count(*) from agent_capability_version", Long.class)).isEqualTo(count);
        var installed = transactions.execute(status -> service.publish(original, prepared, before, io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(AgentCapabilitySpecification.from(installed.version())).isEqualTo(definition.specification());
        assertThat(installed.version().createdBy()).isEqualTo(original.actor().actorId());
        assertThat(installed.version().scope().tenantId()).isEqualTo(owner.tenantId());
        assertThat(service.export(original, owner, definition.code(), installed.version().id()).version().id()).isEqualTo(installed.version().id());
        assertThat(service.exportVersion(original, owner, definition.code(), 1).version().id()).isEqualTo(installed.version().id());
        var catalogScope = owner.scope();
        var sourcePage = catalog.resources(access(owner.appId()), "AGENT_CAPABILITY", catalogScope, definition.code(),
                io.saasforge.app.web.page.PageRequest.of(1, 20));
        assertThat(sourcePage.items()).singleElement().satisfies(row -> {
            assertThat(row.code()).isEqualTo(definition.code());
            assertThat(row.metadataScope()).isEqualTo(catalogScope);
            assertThat(row.tenantCode()).isEqualTo(owner.tenantId() == null ? null : "admin");
        });
        assertThat(catalog.versions(access(owner.appId()), "AGENT_CAPABILITY", catalogScope, definition.code(),
                io.saasforge.app.web.page.PageRequest.of(1, 20)).items()).singleElement()
                .satisfies(row -> {
                    assertThat(row.id()).isEqualTo(installed.version().id().toString());
                    assertThat(row.exportable()).isTrue();
                });
        assertThat(catalog.exactVersion(access(owner.appId()), "AGENT_CAPABILITY", catalogScope, definition.code(), installed.version().id()).id())
                .isEqualTo(installed.version().id().toString());
        assertThatThrownBy(() -> service.export(original, owner, definition.code(), 1L)).isInstanceOf(RuntimeException.class);
        long foreignApp = owner.appId() == 1L ? 2L : 1L;
        assertThatThrownBy(() -> service.export(context(foreignApp), new NativeMetadataOwner(owner.scope(), foreignApp, owner.tenantId()),
                definition.code(), installed.version().id())).isInstanceOf(RuntimeException.class);
        var portableJson = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter(service, authentication, definitions, permissionCatalog, mcpConnections, portableJson);
        var sourceAccess = access(owner.appId());
        var sourceKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_CAPABILITY", owner.scope().name(), sourceAccess.appCode(),
                owner.tenantId() == null ? null : "admin", definition.code());
        var artifact = exporter.export(sourceAccess, new io.saasforge.metadatarelease.core.model.ExportRequest(sourceKey, installed.version().id(), "capability-source"));
        assertThat(artifact.ref().version()).isEqualTo("1");
        assertThat(artifact.payloadJson()).doesNotContain(installed.version().id().toString()).doesNotContain("agent:capability:read");
        assertThat(artifact.environmentRequirements()).extracting(io.saasforge.metadatarelease.core.model.EnvironmentRequirement::kind)
                .containsExactlyInAnyOrderElementsOf(owner.tenantId() == null ? List.of("PERMISSION", "CODE_EXECUTOR") : List.of("PERMISSION", "CODE_EXECUTOR", "TENANT"));
        assertThat(exporter.exportDependency(sourceAccess, artifact.ref())).isEqualTo(artifact);
        assertThatThrownBy(() -> exporter.export(sourceAccess, new io.saasforge.metadatarelease.core.model.ExportRequest(sourceKey, 1L, "capability-source")))
                .isInstanceOf(RuntimeException.class);
        var restoration = service.prepareRestoration(original, prepared, installed.version().id(), installed.after(), null, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, prepared, installed.version().id(), installed.after(), restoration));
        var exactScope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        assertThat(definitions.findExactById(exactScope, restored.root().id())).contains(restored.root());
        assertThat(definitions.findExactById(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId() == 1L ? 2L : 1L, owner.tenantId()), restored.root().id())).isEmpty();
        assertThat(service.projection(restored)).isNull();
        assertThat(exporter.exportDependency(sourceAccess, artifact.ref())).isEqualTo(artifact);
        assertThat(service.export(original, owner, definition.code(), installed.version().id()).version().status()).isEqualTo(AgentCapabilityVersionStatus.RETIRED);
        assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, prepared, installed.version().id(), restored, restoration)))
                .isInstanceOf(RuntimeException.class);
        var next = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        assertThat(transactions.execute(status -> service.publish(original, next, restored, io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT)).version().ref().capabilityVersion()).isEqualTo(2);
    }
    @ParameterizedTest @MethodSource("owners")
    void previousContentRestoresAsNewPublicationWithoutAliasChanges(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var first = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed1 = transactions.execute(status -> service.publish(original, first, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var desired = new AgentCapabilityInstallationService.Definition(definition.code(), "Changed name", definition.kind(), definition.specification());
        var second = service.prepare(original, owner, reference(), desired, access(original.appId()).requireExecutionFence());
        var installed2 = transactions.execute(status -> service.publish(original, second, installed1.after(), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var prior = service.installationBeforeProjection(original, second, installed2.version().id());
        var restoration = service.prepareRestoration(original, second, installed2.version().id(), installed2.after(), prior, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, second, installed2.version().id(), installed2.after(), restoration));
        assertThat(service.projection(restored)).isEqualTo(definition);
        assertThat(service.exportVersion(original, owner, definition.code(), 3).version().id()).isNotEqualTo(installed1.version().id());
        assertThat(service.export(original, owner, definition.code(), installed2.version().id()).version().status()).isEqualTo(AgentCapabilityVersionStatus.RETIRED);
        assertThat(restored.history().maxOrdinal()).isEqualTo(3);
    }
    @ParameterizedTest @MethodSource("owners")
    void publishedNativeContentCannotBeChangedOrDeleted(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition(); var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThatThrownBy(() -> jdbc.update("update agent_capability_version set content_hash=? where id=?", "f".repeat(64), installed.version().id()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from agent_capability_version where id=?", installed.version().id()))
                .isInstanceOf(DataAccessException.class);
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs = {1L, 2L})
    void noneRestorationRestoresOrdinaryAppInheritance(long appId) {
        var original = context(appId); var definition = definition();
        var appOwner = new NativeMetadataOwner(MetadataScope.APP, appId, null);
        var first = service.prepare(original, appOwner, reference(), definition, access(original.appId()).requireExecutionFence());
        var app = transactions.execute(status -> service.publish(original, first, service.inspect(original, appOwner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var tenantOwner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L);
        var second = service.prepare(original, tenantOwner, reference(), definition, access(original.appId()).requireExecutionFence());
        var tenant = transactions.execute(status -> service.publish(original, second, service.inspect(original, tenantOwner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var plan = service.prepareRestoration(original, second, tenant.version().id(), tenant.after(), null, access(original.appId()).requireExecutionFence());
        transactions.execute(status -> service.restore(original, second, tenant.version().id(), tenant.after(), plan));
        var access = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(appId, 1L);
        assertThat(definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), definition.code()).orElseThrow().id()).isEqualTo(app.after().root().id());
        assertThat(service.inspect(original, tenantOwner, definition.code()).history().maxOrdinal()).isEqualTo(1);
        var next = service.prepare(original, tenantOwner, reference(), definition, access(original.appId()).requireExecutionFence());
        var recreated = transactions.execute(status -> service.publish(original, next, service.inspect(original, tenantOwner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(recreated.version().scope().tenantId()).isEqualTo(1L);
        assertThat(definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), definition.code()).orElseThrow().id()).isEqualTo(tenant.after().root().id());
    }
    @ParameterizedTest @MethodSource("owners")
    void noneRestorationPreservesUnpublishedAuthorPresentation(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var id = com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        var author = new io.saasforge.agent.core.capability.AgentCapability(id, scope, definition.code(), "Author name", definition.kind(), io.saasforge.agent.core.capability.AgentCapabilityStatus.ACTIVE, original.actor().actorId(), java.time.Instant.EPOCH, original.actor().actorId(), java.time.Instant.EPOCH, 0L);
        transactions.execute(status -> { definitions.insert(author); return null; });
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var plan = service.prepareRestoration(original, prepared, installed.version().id(), installed.after(), null, access(original.appId()).requireExecutionFence());
        var restored = transactions.execute(status -> service.restore(original, prepared, installed.version().id(), installed.after(), plan));
        assertThat(restored.root().name()).isEqualTo("Author name");
        assertThat(definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), definition.code()).orElseThrow().id()).isEqualTo(author.id());
        var actionId = jdbc.queryForObject("select id from metadata_native_installation_action where resource_type=? and native_version_id=? and action='RESTORE'", Long.class,
                "AGENT_CAPABILITY", installed.version().id());
        assertThatThrownBy(() -> jdbc.update("update metadata_native_installation_action set actor_id=999 where id=?", actionId))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from metadata_native_installation_action where id=?", actionId))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void disabledParentKeepsAuditedExactSourceButCannotPublishOrRestore(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = definition();
        var prepared = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var installed = transactions.execute(status -> service.publish(original, prepared, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        jdbc.update("update agent_capability set status='DISABLED',updated_by=?,updated_at=now(),version_no=version_no+1 where id=?",
                original.actor().actorId(), installed.after().root().id());
        assertThat(service.export(original, owner, definition.code(), installed.version().id()).version().id()).isEqualTo(installed.version().id());
        assertThatThrownBy(() -> service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.prepareRestoration(original, prepared, installed.version().id(),
                service.inspect(original, owner, definition.code()), null, access(original.appId()).requireExecutionFence())).isInstanceOf(RuntimeException.class);
    }
    @ParameterizedTest @MethodSource("owners")
    void activeCompensationDependencyPreventsAutomaticRestorationUntilItIsWithdrawn(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var firstDefinition = definition();
        var firstPrepared = service.prepare(original, owner, reference(), firstDefinition, access(original.appId()).requireExecutionFence());
        var first = transactions.execute(status -> service.publish(original, firstPrepared, service.inspect(original, owner, firstDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var nextDefinition = definition(); var spec = nextDefinition.specification();
        var compensated = new AgentCapabilitySpecification(spec.executionTarget(), spec.inputSchema(), spec.outputSchema(), spec.dataClassification(), spec.requiredPermissions(),
                spec.allowedPrincipalTypes(), spec.allowedAuthenticationMethods(), spec.audiences(), spec.riskLevel(), spec.minimumApprovalMode(), spec.idempotencyMode(),
                spec.retryPolicyPayload(), spec.costModelPayload(), spec.timeoutMillis(), spec.maxInputBytes(), spec.maxOutputBytes(), first.version().id());
        var dependent = new AgentCapabilityInstallationService.Definition(nextDefinition.code(), nextDefinition.name(), nextDefinition.kind(), compensated);
        var secondPrepared = service.prepare(original, owner, reference(), dependent, access(original.appId()).requireExecutionFence());
        var second = transactions.execute(status -> service.publish(original, secondPrepared, service.inspect(original, owner, dependent.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThatThrownBy(() -> service.prepareRestoration(original, firstPrepared, first.version().id(), first.after(), null, access(original.appId()).requireExecutionFence()))
                .isInstanceOf(RuntimeException.class).hasMessageContaining("REFERENCED");
        var secondPlan = service.prepareRestoration(original, secondPrepared, second.version().id(), second.after(), null, access(original.appId()).requireExecutionFence());
        transactions.execute(status -> service.restore(original, secondPrepared, second.version().id(), second.after(), secondPlan));
        var firstPlan = service.prepareRestoration(original, firstPrepared, first.version().id(), first.after(), null, access(original.appId()).requireExecutionFence());
        assertThat(transactions.execute(status -> service.restore(original, firstPrepared, first.version().id(), first.after(), firstPlan)).selected()).isNull();
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs = {1, 2})
    void mcpPortableSourceKeepsCompleteGovernanceAndFreezesHistoricalDiscoveryWithoutSourceIds(long appId) {
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L); var original = context(appId);
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(appId, 1L); var mapper = new tools.jackson.databind.json.JsonMapper(); var now = clock.instant();
        var connection = io.saasforge.agent.core.mcp.AgentMcpConnection.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), scope,
                "source_" + UUID.randomUUID().toString().replace("-", ""), "Source", null,
                io.saasforge.agent.core.mcp.AgentMcpTransport.STREAMABLE_HTTP, "https://source-mcp.example.com/mcp", mapper.createObjectNode(), PrincipalType.SYS_USER, original.actor().actorId(), now);
        var tool = mapper.createObjectNode().put("name", "inspect"); tool.set("inputSchema", mapper.createObjectNode().put("type", "object"));
        tool.set("outputSchema", mapper.createObjectNode().put("type", "object")); var tools = mapper.createArrayNode().add(tool);
        var snapshot = io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot.succeeded(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), scope,
                connection.id(), 1, tools, mapper.createArrayNode(), mapper.createArrayNode(), mapper.createArrayNode(), PrincipalType.SYS_USER,
                original.actor().actorId(), now, connection.versionNo());
        transactions.execute(status -> { mcpConnections.insert(connection); mcpConnections.insertDiscoverySnapshot(snapshot); return null; });
        var client = new io.saasforge.agent.port.mcp.AgentMcpClient() {
            public io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult discover(io.saasforge.agent.core.mcp.AgentMcpConnection value, java.time.Duration timeout) {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return new io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult(tools, mapper.createArrayNode(), mapper.createArrayNode(), mapper.createArrayNode(), null);
            }
            public io.saasforge.agent.port.mcp.AgentMcpToolCallResult callTool(io.saasforge.agent.port.mcp.AgentMcpToolCallCommand command) {
                throw new UnsupportedOperationException("Publication fixture does not execute tools");
            }
        };
        var nativeMcp = new AgentCapabilityInstallationService(definitions, new io.saasforge.agent.application.capability.McpCapabilityDeployment(mcpConnections, client, "f".repeat(64)),
                authority, journal, clock, withdrawals);
        var source = definition(); var s = source.specification();
        var input = io.saasforge.agent.application.mcp.AgentMcpCapabilitySchemas.input(connection, snapshot, tool, "inspect");
        var spec = new AgentCapabilitySpecification(AgentCapabilityExecutionTarget.MCP, input, io.saasforge.agent.application.mcp.AgentMcpToolSchemas.outputSchema(tool),
                s.dataClassification(), s.requiredPermissions(), s.allowedPrincipalTypes(), s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(),
                s.idempotencyMode(), s.retryPolicyPayload(), s.costModelPayload(), s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes(), null);
        var definition = new AgentCapabilityInstallationService.Definition(source.code(), source.name(), source.kind(), spec);
        var preparation = nativeMcp.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var applied = transactions.execute(status -> nativeMcp.publish(original, preparation, nativeMcp.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter(nativeMcp, authentication, definitions, permissionCatalog,
                mcpConnections, new io.saasforge.metadatarelease.core.json.PortableArtifactJson());
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_CAPABILITY", "TENANT", original.appCode(), "admin", definition.code());
        var artifact = exporter.export(access(appId), new io.saasforge.metadatarelease.core.model.ExportRequest(key, applied.version().id(), "mcp-source"));
        assertThat(artifact.payloadJson()).doesNotContain(connection.id().toString(), snapshot.id().toString(), connection.endpointUri(), connection.code());
        assertThat(artifact.environmentRequirements()).extracting(io.saasforge.metadatarelease.core.model.EnvironmentRequirement::kind).containsExactlyInAnyOrder("PERMISSION", "MCP_TOOL", "TENANT");
        var portable = io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableContent.decode(artifact.payloadJson());
        assertThat(portable.specification().inputSchema()).isEqualTo(tool.get("inputSchema"));
        assertThat(portable.specification().costModelPayload()).isEqualTo(s.costModelPayload());
        assertThat(exporter.exportDependency(access(appId), artifact.ref())).isEqualTo(artifact);
        var disabled = connection.updateConfig(connection.name(), connection.description(), connection.transport(), connection.endpointUri(),
                connection.egressPolicy(), io.saasforge.agent.core.mcp.AgentMcpConnectionStatus.DISABLED, PrincipalType.SYS_USER, original.actor().actorId(), now.plusMillis(1));
        assertThat(Boolean.TRUE.equals(transactions.execute(status -> mcpConnections.updateIfVersionMatches(disabled, connection.versionNo())))).isTrue();
        assertThat(exporter.exportDependency(access(appId), artifact.ref())).isEqualTo(artifact);
    }
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort deployment;
    @Autowired io.saasforge.app.metadatarelease.adapter.AgentCapabilityMetadataContributor configuredContributor;
    @Autowired io.saasforge.metadatarelease.core.ReleaseBundleService configuredBundles;
    @Autowired io.saasforge.iam.port.IamAppRepository apps;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;

    @ParameterizedTest @MethodSource("owners")
    void portablePublicationUsesNativeReadinessAndExactHistoryWithoutPreparationWrites(NativeMetadataOwner owner) throws Exception {
        var access = access(owner.appId()); var original = access.securityContext(); var definition = definition();
        var nativeReady = service.prepare(original, owner, reference(), definition, access(original.appId()).requireExecutionFence());
        var nativeApplied = transactions.execute(status -> service.publish(original, nativeReady, service.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter(service, authentication, definitions, permissionCatalog, mcpConnections, json);
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_CAPABILITY", owner.scope().name(), access.appCode(), owner.tenantId() == null ? null : "admin", definition.code());
        var artifact = exporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(key, nativeApplied.version().id(), "capability-portable"));
        var tenants = new io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver(authentication, apps);
        var provider = org.mockito.Mockito.mock(io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider.class);
        org.mockito.Mockito.when(provider.definition()).thenReturn(new io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition(definition.code(),
                definition.specification().inputSchema(), definition.specification().outputSchema(), "f".repeat(64)));
        var executors = new io.saasforge.app.metadatarelease.adapter.binding.ExecutorBindingResolver(List.of(provider));
        var permissions = new io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver(permissionCatalog);
        var resolvers = List.<io.saasforge.metadatarelease.port.EnvironmentBindingResolver>of(executors, permissions);
        var bindings = new java.util.LinkedHashMap<String, io.saasforge.metadatarelease.core.model.BindingSnapshot>();
        for (var requirement : artifact.environmentRequirements()) {
            var scope = new io.saasforge.metadatarelease.core.model.BindingScope(access, owner, "metadata-release:binding:read");
            io.saasforge.metadatarelease.core.model.ResolvedBinding binding;
            if (requirement.kind().equals("TENANT")) binding = tenants.resolve(scope, requirement, new io.saasforge.metadatarelease.core.model.BindingValue.Tenant(owner.tenantId()));
            else {
                var resolver = resolvers.stream().filter(value -> value.kind().name().equals(requirement.kind())).findFirst().orElseThrow();
                var selected = resolver.candidates(scope, requirement, new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 20, "")).items().getFirst();
                binding = resolver.resolve(scope, requirement, selected.value());
            }
            bindings.put(requirement.logicalKey(), new io.saasforge.metadatarelease.core.model.BindingSnapshot(IdWorker.getId(), 1, requirement.logicalKey(), binding, json.digestValue(binding)));
        }
        var roots = List.of(artifact.ref()); var artifacts = List.of(artifact); var code = "capability-" + IdWorker.getId();
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, code, roots, artifacts, json.digestValue(java.util.Map.of("schemaVersion", 2, "originBundleKey", code, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, artifact.ref().originDomain()), bundle, code, "Native capability protocol"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", access.appId(), receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), access.appId(), 1L, receipt.installationId(), 1,
                artifact, owner, java.util.Map.of(), bindings, java.util.Map.of(), access.actor(), access.actor(), clock.instant());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var contributor = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityMetadataContributor(service, exporter, deployment,
                mcpConnections, tenants, resolvers, installationMaterials, json, clock);
        var application = (io.saasforge.metadatarelease.port.MetadataApplicationContributor) contributor;
        assertThat(configuredContributor.descriptor().resourceType()).isEqualTo("AGENT_CAPABILITY");
        assertThat(configuredBundles.resourceTypes()).extracting(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor::resourceType).contains("AGENT_CAPABILITY");
        long beforeCount = jdbc.queryForObject("select count(*) from agent_capability_version", Long.class);
        var scope = new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1);
        var ready = contributor.prepare(scope, new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(ready.validation().valid()).isTrue(); assertThat(ready.candidate()).isNull();
        assertThat(ready.requiredGates()).contains(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.READINESS);
        assertThat(jdbc.queryForObject("select count(*) from agent_capability_version", Long.class)).isEqualTo(beforeCount);
        var changedProofs = ready.evidence().stream().map(proof -> proof.kind() != io.saasforge.metadatarelease.core.model.GateEvidence.Kind.READINESS ? proof :
                new io.saasforge.metadatarelease.core.model.GateEvidence(proof.id(), proof.kind(), proof.subject(), proof.outcome(), proof.validatorVersion(),
                        proof.actor(), proof.issuedAt(), proof.expiresAt(), "0".repeat(64))).toList();
        var changedReadiness = new io.saasforge.metadatarelease.core.model.PreparedArtifact(material, ready.mode(), null, ready.requiredGates(), changedProofs, ready.validation());
        assertThat(contributor.verify(scope, changedReadiness).valid()).isFalse();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(ready, access.actor(), clock.instant()));
        var plan = application.preview(access, receipt.installationId(), ready, java.util.Map.of()); assertThat(plan.findings()).isEmpty();
        assertThat(plan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REUSE);
        var applied = transactions.execute(status -> application.apply(access, receipt.installationId(), plan, application.lockHead(access, plan), java.util.Map.of()));
        var actual = service.export(original, owner, definition.code(), applied.nativeVersion().versionId());
        assertThat(actual.definition()).isEqualTo(definition); assertThat(actual.version().id()).isEqualTo(nativeApplied.version().id());
        assertThat(applied.before()).isEqualTo(applied.after());
        var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,
                java.util.Map.of(artifact.ref(), plan), java.util.Map.of(), java.util.Map.of(artifact.ref(), applied.nativeVersion()), java.util.Map.of(plan.key(), applied.after()));
        assertThat(application.validateFinalState(access, view).valid()).isTrue();
        var revert = application.previewRevert(access, applied, applied.after(), java.util.Map.of(), java.util.Map.of()); assertThat(revert.findings()).isEmpty();
        transactions.execute(status -> application.revert(access, receipt.installationId(), revert, application.lockRevertHead(access, revert), java.util.Map.of()));
        assertThat(service.projection(service.inspect(original, owner, definition.code()))).isEqualTo(definition);
        assertThat(service.export(original, owner, definition.code(), applied.nativeVersion().versionId()).version().status()).isEqualTo(AgentCapabilityVersionStatus.ACTIVE);
        assertThat(jdbc.queryForObject("select count(*) from agent_capability_version", Long.class)).isEqualTo(beforeCount);
        assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where installation_id=?", Long.class, receipt.installationId())).isZero();
        var foreignAccess = access(owner.appId() == 1L ? 2L : 1L);
        assertThatThrownBy(() -> contributor.verify(new io.saasforge.metadatarelease.core.model.InstallScope(foreignAccess, receipt.installationId(), 1), ready)).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest @MethodSource("owners")
    void portableCompensationBindsTheExactNewDependencyVersion(NativeMetadataOwner owner) {
        var access = access(owner.appId()); var original = access.securityContext(); var child = definition();
        var childReady = service.prepare(original, owner, reference(), child, access(original.appId()).requireExecutionFence());
        var childSource = transactions.execute(status -> service.publish(original, childReady, service.inspect(original, owner, child.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var parent = definition(); var s = parent.specification();
        parent = new AgentCapabilityInstallationService.Definition(parent.code(), parent.name(), parent.kind(),
                new AgentCapabilitySpecification(s.executionTarget(), s.inputSchema(), s.outputSchema(), s.dataClassification(), s.requiredPermissions(), s.allowedPrincipalTypes(),
                        s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(), s.idempotencyMode(), s.retryPolicyPayload(), s.costModelPayload(),
                        s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes(), childSource.version().id()));
        var parentDefinition = parent;
        var parentReady = service.prepare(original, owner, reference(), parentDefinition, access(original.appId()).requireExecutionFence());
        var parentSource = transactions.execute(status -> service.publish(original, parentReady, service.inspect(original, owner, parentDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var exporter = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter(service, authentication, definitions, permissionCatalog, mcpConnections, json);
        var parentKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_CAPABILITY", owner.scope().name(), access.appCode(), owner.tenantId() == null ? null : "admin", parentDefinition.code());
        var parentArtifact = exporter.export(access, new io.saasforge.metadatarelease.core.model.ExportRequest(parentKey, parentSource.version().id(), "compensation-portable"));
        var childArtifact = exporter.exportDependency(access, parentArtifact.dependencies().getFirst());
        // A genuinely different current target forces a new dependency version, unlike exact CURRENT reuse.
        var targetChild = new AgentCapabilityInstallationService.Definition(child.code(), child.name() + " target", child.kind(), child.specification());
        var targetChildPrepared = service.prepare(original, owner, reference(), targetChild, access.requireExecutionFence());
        transactions.executeWithoutResult(status -> service.publish(original, targetChildPrepared,
                service.inspect(original, owner, child.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var providers = Stream.of(child, parentDefinition).map(value -> {
            var provider = org.mockito.Mockito.mock(io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider.class);
            org.mockito.Mockito.when(provider.definition()).thenReturn(new io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition(value.code(),
                    value.specification().inputSchema(), value.specification().outputSchema(), "f".repeat(64)));
            return provider;
        }).toList();
        var tenants = new io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver(authentication, apps);
        var executors = new io.saasforge.app.metadatarelease.adapter.binding.ExecutorBindingResolver(providers);
        var permissions = new io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver(permissionCatalog);
        var resolvers = List.<io.saasforge.metadatarelease.port.EnvironmentBindingResolver>of(executors, permissions);
        var contributor = new io.saasforge.app.metadatarelease.adapter.AgentCapabilityMetadataContributor(service, exporter, deployment, mcpConnections, tenants,
                resolvers, installationMaterials, json, clock);
        var roots = List.of(parentArtifact.ref()); var artifacts = List.of(childArtifact, parentArtifact); var code = "compensation-" + IdWorker.getId();
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, code, roots, artifacts, json.digestValue(java.util.Map.of("schemaVersion", 2, "originBundleKey", code, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, parentArtifact.ref().originDomain()), bundle, code, "Portable compensation"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", access.appId(), receipt.installationId());
        var childPrepared = prepareGraphMaterial(access, owner, childArtifact, java.util.Map.of(), receipt.installationId(), contributor, tenants, resolvers, json);
        var parentPrepared = prepareGraphMaterial(access, owner, parentArtifact, java.util.Map.of(childArtifact.ref(), childPrepared.reference()), receipt.installationId(), contributor, tenants, resolvers, json);
        var childPlan = contributor.preview(access, receipt.installationId(), childPrepared, java.util.Map.of());
        var parentPlan = contributor.preview(access, receipt.installationId(), parentPrepared, java.util.Map.of(childArtifact.ref(), childPlan));
        assertThat(parentPlan.dependencies()).containsExactly(childPrepared.reference());
        var childApplied = transactions.execute(status -> contributor.apply(access, receipt.installationId(), childPlan, contributor.lockHead(access, childPlan), java.util.Map.of()));
        var parentApplied = transactions.execute(status -> contributor.apply(access, receipt.installationId(), parentPlan, contributor.lockHead(access, parentPlan),
                java.util.Map.of(childArtifact.ref(), childApplied.nativeVersion())));
        var actual = service.export(original, owner, parentDefinition.code(), parentApplied.nativeVersion().versionId());
        assertThat(actual.version().compensationCapabilityVersionId()).isEqualTo(childApplied.nativeVersion().versionId()).isNotEqualTo(childSource.version().id());
        var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,
                java.util.Map.of(childArtifact.ref(), childPlan, parentArtifact.ref(), parentPlan), java.util.Map.of(),
                java.util.Map.of(childArtifact.ref(), childApplied.nativeVersion(), parentArtifact.ref(), parentApplied.nativeVersion()),
                java.util.Map.of(childPlan.key(), childApplied.after(), parentPlan.key(), parentApplied.after()));
        assertThat(contributor.validateFinalState(access, view).valid()).isTrue();
        assertThat(contributor.previewRevert(access, childApplied, childApplied.after(), java.util.Map.of(), java.util.Map.of()).findings()).isNotEmpty();
        var packageItems = java.util.Map.of(childArtifact.ref(), childApplied, parentArtifact.ref(), parentApplied);
        var outsider = definition(); var outsideSpec = outsider.specification();
        var outsideDefinition = new AgentCapabilityInstallationService.Definition(outsider.code(), outsider.name(), outsider.kind(),
                new AgentCapabilitySpecification(outsideSpec.executionTarget(), outsideSpec.inputSchema(), outsideSpec.outputSchema(), outsideSpec.dataClassification(), outsideSpec.requiredPermissions(),
                        outsideSpec.allowedPrincipalTypes(), outsideSpec.allowedAuthenticationMethods(), outsideSpec.audiences(), outsideSpec.riskLevel(), outsideSpec.minimumApprovalMode(),
                        outsideSpec.idempotencyMode(), outsideSpec.retryPolicyPayload(), outsideSpec.costModelPayload(), outsideSpec.timeoutMillis(), outsideSpec.maxInputBytes(), outsideSpec.maxOutputBytes(),
                        childApplied.nativeVersion().versionId()));
        var outsidePrepared = service.prepare(original, owner, reference(), outsideDefinition, access(original.appId()).requireExecutionFence());
        var outsideApplied = transactions.execute(status -> service.publish(original, outsidePrepared, service.inspect(original, owner, outsideDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        assertThat(contributor.previewRevert(access, childApplied, childApplied.after(), java.util.Map.of(), packageItems).findings())
                .as("An exact consumer from another installation must still block").isNotEmpty();
        var outsideRestore = service.prepareRestoration(original, outsidePrepared, outsideApplied.version().id(), outsideApplied.after(), null, access(original.appId()).requireExecutionFence());
        transactions.executeWithoutResult(status -> service.restore(original, outsidePrepared, outsideApplied.version().id(), outsideApplied.after(), outsideRestore));
        var childRevert = contributor.previewRevert(access, childApplied, childApplied.after(), java.util.Map.of(), packageItems);
        assertThat(childRevert.findings()).as("Whole-package preview must allow its exact installed compensation consumer").isEmpty();
        var parentRevert = contributor.previewRevert(access, parentApplied, parentApplied.after(), java.util.Map.of(childArtifact.ref(), childRevert), packageItems);
        assertThat(parentRevert.findings()).isEmpty();
        assertThat(parentRevert.restoredDependencies()).singleElement().satisfies(dependency -> {
            assertThat(dependency.versionId()).isEqualTo(childSource.version().id());
            assertThat(dependency.requiresCurrent()).isFalse();
            assertThat(dependency.key().owner()).isEqualTo(owner);
        });
        var packagePlans = java.util.Map.of(childArtifact.ref(), childRevert, parentArtifact.ref(), parentRevert);
        contributor.revalidateRevert(access, receipt.installationId(), childRevert, packagePlans);
        contributor.revalidateRevert(access, receipt.installationId(), parentRevert, packagePlans);
        var order = new io.saasforge.metadatarelease.core.application.MetadataRevertPlanner().order(List.of(childRevert, parentRevert));
        assertThat(order).containsExactly(parentRevert, childRevert);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> transactions.execute(status -> contributor.revert(access, receipt.installationId(), childRevert,
                contributor.lockRevertHead(access, childRevert), java.util.Map.of()))).hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            contributor.revert(access, receipt.installationId(), parentRevert, contributor.lockRevertHead(access, parentRevert), java.util.Map.of());
            contributor.revert(access, receipt.installationId(), childRevert, contributor.lockRevertHead(access, childRevert), java.util.Map.of());
            throw new IllegalStateException("INJECTED_PACKAGE_FAILURE");
        })).hasMessage("INJECTED_PACKAGE_FAILURE");
        assertThat(contributor.inspectHead(access, parentPlan)).isEqualTo(parentApplied.after());
        assertThat(contributor.inspectHead(access, childPlan)).isEqualTo(childApplied.after());
        transactions.executeWithoutResult(status -> {
            contributor.revert(access, receipt.installationId(), parentRevert, contributor.lockRevertHead(access, parentRevert), java.util.Map.of());
            contributor.revert(access, receipt.installationId(), childRevert, contributor.lockRevertHead(access, childRevert), java.util.Map.of());
        });
        assertThat(service.inspect(original, owner, parentDefinition.code()).selected().compensationCapabilityVersionId()).isEqualTo(childSource.version().id());
    }
    private io.saasforge.metadatarelease.core.model.PreparedArtifact prepareGraphMaterial(
            io.saasforge.metadatarelease.core.model.ReleaseAccess access, NativeMetadataOwner owner,
            io.saasforge.metadatarelease.core.model.PortableArtifact artifact,
            java.util.Map<io.saasforge.metadatarelease.core.model.ArtifactRef, io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference> dependencies,
            Long installationId, io.saasforge.app.metadatarelease.adapter.AgentCapabilityMetadataContributor contributor,
            io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver tenants,
            List<io.saasforge.metadatarelease.port.EnvironmentBindingResolver> resolvers, io.saasforge.metadatarelease.core.json.PortableArtifactJson json) {
        var bindings = new java.util.LinkedHashMap<String, io.saasforge.metadatarelease.core.model.BindingSnapshot>();
        for (var requirement : artifact.environmentRequirements()) {
            var scope = new io.saasforge.metadatarelease.core.model.BindingScope(access, owner, "metadata-release:binding:read");
            var resolver = requirement.kind().equals("TENANT") ? tenants : resolvers.stream().filter(value -> value.kind().name().equals(requirement.kind())).findFirst().orElseThrow();
            var selected = resolver.candidates(scope, requirement, new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 100, "")).items().getFirst();
            var binding = resolver.resolve(scope, requirement, selected.value());
            bindings.put(requirement.logicalKey(), new io.saasforge.metadatarelease.core.model.BindingSnapshot(IdWorker.getId(), 1, requirement.logicalKey(), binding, json.digestValue(binding)));
        }
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), access.appId(), 1L, installationId, 1, artifact, owner,
                dependencies, bindings, java.util.Map.of(), access.actor(), access.actor(), clock.instant());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var ready = contributor.prepare(new io.saasforge.metadatarelease.core.model.InstallScope(access, installationId, 1), new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(ready.validation().valid()).isTrue();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(ready, access.actor(), clock.instant()));
        return ready;
    }

    static AgentCapabilityInstallationService.Definition definition() {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var spec = new AgentCapabilitySpecification(AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                mapper.createObjectNode().put("type", "object"), mapper.createObjectNode().put("type", "object"),
                AgentDataClassification.CONFIDENTIAL, Set.of("agent:capability:read"), Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER), Set.of("agent-runtime"), AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE, AgentCapabilityIdempotencyMode.IDEMPOTENT,
                mapper.createObjectNode().put("maxAttempts", 2), mapper.createObjectNode().put("units", new BigDecimal("0.123456789123456789")),
                12000, 65536, 131072, null);
        return new AgentCapabilityInstallationService.Definition("portable_" + UUID.randomUUID().toString().replace("-", ""), "Portable capability",
                AgentCapabilityKind.TOOL, spec);
    }
    private static NativeInstallationReference reference() {
        return new NativeInstallationReference(IdWorker.getId(), 1, "a".repeat(64));
    }
    /** A controlled in-process deployment; this fixture proves native persistence, not remote providers. */
    @TestConfiguration(proxyBeanMethods = false)
    static class ResourceFixture {
        @Bean AgentCapabilityDeploymentPort deployment() {
            return new AgentCapabilityDeploymentPort() {
                public Evidence inspect(SecurityContext original, NativeMetadataOwner owner,
                        AgentCapabilityDeclaration declaration, io.saasforge.metadata.installation.NativeExecutionFence fence) {
                    if (declaration.specification().executionTarget() != AgentCapabilityExecutionTarget.LOCAL_TRUSTED)
                        throw new IllegalArgumentException("Native fixture only deploys controlled in-process capabilities");
                    return new Evidence(AgentCapabilityInstallationService.digest(declaration));
                }
                public Evidence lock(SecurityContext original, NativeMetadataOwner owner,
                        AgentCapabilityDeclaration declaration) { return new Evidence(io.saasforge.agent.application.capability.AgentCapabilityInstallationService.digest(declaration)); }
                public void verifyNativeVersion(AgentCapabilityVersion row) {
                    if (!row.contentHash().equals(AgentCapabilityInstallationService.digest(AgentCapabilitySpecification.from(row))))
                        throw new IllegalArgumentException("Native content hash mismatch");
                }
                public AgentCapabilityVersion materialize(SecurityContext original, NativeMetadataOwner owner,
                        AgentCapabilityDeclaration declaration, Long parentId, Long versionId,
                        AgentCapabilityRef ref, Instant now, Evidence evidence) {
                    if (!evidence.equals(lock(original, owner, declaration))) throw new IllegalArgumentException("Native deployment changed");
                    var spec = declaration.specification();
                    return new AgentCapabilityVersion(versionId,
                            io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()), parentId, ref, declaration.kind(), spec.executionTarget(),
                            AgentCapabilityVersionStatus.STAGED, spec.inputSchema(), spec.outputSchema(), spec.dataClassification(), spec.requiredPermissions(),
                            spec.allowedPrincipalTypes(), spec.allowedAuthenticationMethods(), spec.audiences(), spec.riskLevel(), spec.minimumApprovalMode(), spec.idempotencyMode(),
                            spec.retryPolicyPayload(), spec.costModelPayload(), spec.timeoutMillis(), spec.maxInputBytes(), spec.maxOutputBytes(), spec.compensationCapabilityVersionId(),
                            AgentCapabilityInstallationService.digest(spec), original.actor().actorId(), null, null, null, now, now, 0);
                }
            };
        }
    }
}
