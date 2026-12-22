package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;

import java.time.Instant;
import java.util.List;

final class ConfigurationVersionTestScenario {

    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");
    private static final String DATA_SOURCE_DIGEST =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private ConfigurationVersionTestScenario() {
    }

    static List<ConfigurationVersionBehavior> draftVersionBehaviors() {
        return List.of(
                behaviorOf(draftDataSourceVersion()),
                behaviorOf(draftQueryVersion()),
                behaviorOf(draftTemplateVersion())
        );
    }

    private static ExchangeDataSourceVersion draftDataSourceVersion() {
        return ExchangeDataSourceVersion.draft(
                21L,
                1L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.reporting-hk",
                "{\"database\":\"reporting\"}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.DATABASE_POLICY,
                7001L,
                NOW
        );
    }

    private static ExchangeQueryVersion draftQueryVersion() {
        return ExchangeQueryVersion.draft(31L, 2L, 1, ExchangeConfigSource.ONLINE, "select 1 as value", QueryDataScope.TENANT, 1L, 21L, DATA_SOURCE_DIGEST, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "{\"columns\":[\"value\"]}", 10_000, 60, 7001L, NOW);
    }

    private static ExchangeTemplateVersion draftTemplateVersion() {
        return ExchangeTemplateVersion.draft(
                41L,
                4L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                null,
                null,
                "record-import",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheet\":\"Records\"}",
                100_000,
                300,
                7001L,
                NOW
        );
    }

    private static ConfigurationVersionBehavior behaviorOf(ExchangeDataSourceVersion version) {
        return new ConfigurationVersionBehavior(
                "data source",
                version.status(),
                version.audit(),
                version.contentDigest(),
                (actorId, eventAt) -> behaviorOf(version.editConfiguration(
                        "{\"database\":\"edited\"}",
                        "{\"schemas\":[\"reporting\"],\"fetchSize\":2000}",
                        actorId,
                        eventAt
                )),
                (actorId, eventAt) -> behaviorOf(version.submit(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.approve(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.reject(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.archive(actorId, eventAt)),
                (digest, status, audit, createdAt) -> behaviorOf(new ExchangeDataSourceVersion(
                        version.versionId(),
                        version.dataSourceId(),
                        version.versionNo(),
                        version.source(),
                        version.databaseType(),
                        version.credentialMode(),
                        version.configRef(),
                        version.credentialEnvelope(),
                        version.connectionConfigJson(),
                        version.resourcePolicyJson(),
                        version.tenantIsolationMode(),
                        digest,
                        status,
                        audit,
                        createdAt
                ))
        );
    }

    private static ConfigurationVersionBehavior behaviorOf(ExchangeQueryVersion version) {
        return new ConfigurationVersionBehavior(
                "query",
                version.status(),
                version.audit(),
                version.contentDigest(),
                (actorId, eventAt) -> behaviorOf(version.editSql(
                        "select 2 as value",
                        actorId,
                        eventAt
                )),
                (actorId, eventAt) -> behaviorOf(version.submit(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.approve(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.reject(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.archive(actorId, eventAt)),
                (digest, status, audit, createdAt) -> behaviorOf(new ExchangeQueryVersion(version.versionId(), version.queryId(), version.versionNo(), version.source(), version.sql(), version.dataScope(), version.dataSourceId(), version.dataSourceVersionId(), version.dataSourceVersionDigest(), version.parameterSchemaJson(), version.outputSchemaJson(), version.maxRows(), version.queryTimeoutSeconds(), digest, status, audit, createdAt, null, true, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), (new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null)).contentDigest()))
        );
    }

    private static ConfigurationVersionBehavior behaviorOf(ExchangeTemplateVersion version) {
        return new ConfigurationVersionBehavior(
                "template",
                version.status(),
                version.audit(),
                version.contentDigest(),
                (actorId, eventAt) -> behaviorOf(version.editDefinition(
                        "{\"sheet\":\"Edited\"}",
                        actorId,
                        eventAt
                )),
                (actorId, eventAt) -> behaviorOf(version.submit(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.approve(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.reject(actorId, eventAt)),
                (actorId, eventAt) -> behaviorOf(version.archive(actorId, eventAt)),
                (digest, status, audit, createdAt) -> behaviorOf(new ExchangeTemplateVersion(
                        version.versionId(),
                        version.templateId(),
                        version.versionNo(),
                        version.source(),
                        version.processingMode(),
                        version.templateFileCode(),
                        version.queryVersionId(),
                        version.importHandlerCode(),
                        version.importCommitMode(),
                        version.importExecutionMode(),
                        version.definitionJson(),
                        version.maxRows(),
                        version.timeoutSeconds(),
                        digest,
                        status,
                        audit,
                        createdAt
                ))
        );
    }

    @FunctionalInterface
    interface TimedActorTransition {

        ConfigurationVersionBehavior apply(Long actorId, Instant eventAt);
    }

    @FunctionalInterface
    interface VersionReconstructor {

        ConfigurationVersionBehavior apply(
                String contentDigest,
                ExchangeVersionStatus status,
                VersionAudit audit,
                Instant createdAt
        );
    }

    record ConfigurationVersionBehavior(
            String type,
            ExchangeVersionStatus status,
            VersionAudit audit,
            String contentDigest,
            TimedActorTransition edit,
            TimedActorTransition submit,
            TimedActorTransition approve,
            TimedActorTransition reject,
            TimedActorTransition archive,
            VersionReconstructor reconstruct
    ) {
    }
}
