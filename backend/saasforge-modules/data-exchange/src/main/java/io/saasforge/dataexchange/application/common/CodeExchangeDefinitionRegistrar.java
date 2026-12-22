package io.saasforge.dataexchange.application.common;

import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class CodeExchangeDefinitionRegistrar {

    private final ExchangeDataSourceRepository dataSources;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public CodeExchangeDefinitionRegistrar(
            ExchangeDataSourceRepository dataSources,
            ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.templates = Objects.requireNonNull(templates, "templates");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public void synchronize(Long appId, Collection<CodeExchangeDefinitionProvider> providers, String executionRef) {
        var execution = CodeVersionExecution.system(executionRef);
        requireAppId(appId);
        Objects.requireNonNull(providers, "providers");
        List<CodeQueryDefinition> definitions = new ArrayList<>();
        List<CodeTemplateDefinition> templateDefinitions = new ArrayList<>();
        for (CodeExchangeDefinitionProvider provider : providers) {
            if (provider == null) {
                throw new IllegalArgumentException("provider must not be null");
            }
            Collection<CodeQueryDefinition> providedQueries = provider.queries();
            if (providedQueries == null) {
                throw new IllegalArgumentException("provider queries must not be null");
            }
            for (CodeQueryDefinition definition : providedQueries) {
                if (definition == null) {
                    throw new IllegalArgumentException("provider query definition must not be null");
                }
                definitions.add(definition);
            }
            Collection<CodeTemplateDefinition> providedTemplates = provider.templates();
            if (providedTemplates == null) {
                throw new IllegalArgumentException("provider templates must not be null");
            }
            for (CodeTemplateDefinition definition : providedTemplates) {
                if (definition == null) {
                    throw new IllegalArgumentException("provider template definition must not be null");
                }
                templateDefinitions.add(definition);
            }
        }
        requireUniqueQueryCodes(definitions);
        requireUniqueTemplateCodes(templateDefinitions);
        for (CodeQueryDefinition definition : definitions) {
            synchronizeQuery(appId, definition, execution);
        }
        for (CodeTemplateDefinition definition : templateDefinitions) {
            synchronizeTemplate(appId, definition, execution);
        }
    }

    /** Explicit administrative installation; unlike startup synchronization this preserves the real actor. */
    @Transactional
    public void synchronizeQueries(io.saasforge.security.SecurityContext context,
                                   Collection<CodeQueryDefinition> definitions) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != io.saasforge.security.PrincipalType.SYS_USER
                || !context.isSuperAdmin() || context.sessionId() == null
                || context.authMethod() != io.saasforge.security.AuthenticationMethod.BEARER) {
            throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
        }

        Long appId = context.appContext().appId();
        requireAppId(appId);
        List<CodeQueryDefinition> queriesToInstall = List.copyOf(definitions);
        requireUniqueQueryCodes(queriesToInstall);
        for (CodeQueryDefinition definition : queriesToInstall) {
            synchronizeQuery(appId, definition, CodeVersionExecution.administrative(context.actor().actorId(), context.traceId()));
        }
    }

    private static void requireAppId(Long appId) {
        Objects.requireNonNull(appId, "appId");
        if (appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
    }

    private static void requireUniqueQueryCodes(List<CodeQueryDefinition> definitions) {
        Set<String> codes = new HashSet<>();
        for (CodeQueryDefinition definition : definitions) {
            if (!codes.add(definition.queryCode())) {
                throw new IllegalArgumentException(
                        "duplicate query code: " + definition.queryCode()
                );
            }
        }
    }

    private static void requireUniqueTemplateCodes(List<CodeTemplateDefinition> definitions) {
        Set<String> codes = new HashSet<>();
        for (CodeTemplateDefinition definition : definitions) {
            if (!codes.add(definition.templateCode())) {
                throw new IllegalArgumentException(
                        "duplicate template code: " + definition.templateCode()
                );
            }
        }
    }

    private void synchronizeTemplate(Long appId, CodeTemplateDefinition definition, CodeVersionExecution execution) {
        Instant now = clock.instant();
        Long queryVersionId = null;
        if (definition.queryCode() != null) {
            ExchangeQuery query = queries.findAppSharedByCode(appId, definition.queryCode())
                    .orElseThrow(() -> ExchangeConfigurationException.notFound(
                            ExchangeResourceType.QUERY,
                            0L
                    ));
            queryVersionId = query.currentPublishedVersionId();
            if (queryVersionId == null) {
                throw ExchangeConfigurationException.stateConflict(
                        "platform query has no current version"
                );
            }
            queries.findAppSharedVersion(appId, queryVersionId)
                    .filter(version -> version.status() == ExchangeVersionStatus.PUBLISHED)
                    .orElseThrow(() -> ExchangeConfigurationException.stateConflict(
                            "platform query current version is not published"
                    ));
        }
        ExchangeTemplate template = templates.findAppSharedByCode(appId, definition.templateCode())
                .orElseGet(() -> {
                    ExchangeTemplate created = ExchangeTemplate.create(
                            idSupplier.get(), appId,
                            definition.templateCode(),
                            definition.direction(),
                            MetadataScope.APP,
                            null,
                            now
                    );
                    templates.saveTemplate(appId, created);
                    return created;
                });
        if (template.direction() != definition.direction()) {
            throw ExchangeConfigurationException.stateConflict(
                    "code template direction cannot change"
            );
        }
        ExchangeTemplateVersion candidate = ExchangeTemplateVersion.publishedCode(
                idSupplier.get(),
                template.templateId(),
                templates.nextVersionNo(appId, template.templateId()),
                definition.processingMode(),
                definition.templateFileCode(),
                queryVersionId,
                definition.importHandlerCode(),
                definition.importCommitMode(),
                definition.importExecutionMode(),
                definition.definitionJson(),
                definition.maxRows(),
                definition.timeoutSeconds(),
                now, execution
        );
        var matchingVersion = templates.findVersionByDigest(
                appId,
                template.templateId(),
                candidate.contentDigest()
        );
        if (matchingVersion.isPresent()) {
            ExchangeTemplateVersion existing = matchingVersion.orElseThrow();
            if (existing.status() == ExchangeVersionStatus.PUBLISHED
                    && existing.versionId().equals(template.currentPublishedVersionId())) {
                return;
            }
            throw ExchangeConfigurationException.stateConflict(
                    "code template digest exists but is not the current published version"
            );
        }
        Long previousVersionId = template.currentPublishedVersionId();
        if (previousVersionId != null) {
            ExchangeTemplateVersion current = templates.findAppSharedVersion(appId, previousVersionId)
                    .orElseThrow(ExchangeConfigurationException::concurrentModification);
            ExchangeTemplateVersion archived = current.archive(
                    execution,
                    now
            );
            if (!templates.transitionVersion(
                    appId,
                    archived,
                    ExchangeVersionStatus.PUBLISHED,
                    current.contentDigest()
            )) {
                throw ExchangeConfigurationException.concurrentModification();
            }
        }
        templates.createPublishedCodeVersion(appId, candidate);
        if (!templates.compareAndSetAppSharedCurrentPublishedVersion(
                appId,
                template.templateId(),
                previousVersionId,
                candidate.versionId(),
                now
        )) {
            throw ExchangeConfigurationException.concurrentModification();
        }
    }

    private void synchronizeQuery(Long appId, CodeQueryDefinition definition, CodeVersionExecution execution) {
        ExchangeDataSource dataSource = dataSources.findAppSharedByCode(appId, definition.dataSourceCode())
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        0L
                ));
        Long dataSourceVersionId = dataSource.currentPublishedVersionId();
        if (dataSourceVersionId == null) {
            throw ExchangeConfigurationException.stateConflict("platform data source has no current version");
        }
        ExchangeDataSourceVersion dataSourceVersion = dataSources.findAppSharedVersion(appId, dataSourceVersionId)
                .filter(version -> version.status() == ExchangeVersionStatus.PUBLISHED)
                .orElseThrow(() -> ExchangeConfigurationException.stateConflict(
                        "platform data source current version is not published"
                ));
        var contract = definition.securityScopeContract();
        if (contract != null && (!contract.dataSourceSecurityPolicyDigest()
                .equals(ExchangeDataSourceSecurityPolicyDigest.calculate(dataSourceVersion))
                || !contract.enforcementMode().name().equals(dataSourceVersion.tenantIsolationMode().name()))) {
            throw ExchangeConfigurationException.stateConflict("code query security contract does not match the published data source");
        }
        Instant now = clock.instant();
        ExchangeQuery query = queries.findAppSharedByCode(appId, definition.queryCode()).orElseGet(() -> {
            ExchangeQuery created = ExchangeQuery.create(
                    idSupplier.get(), appId,
                    definition.queryCode(),
                    MetadataScope.APP,
                    null,
                    now
            );
            queries.saveQuery(appId, created);
            return created;
        });
        ExchangeQueryVersion candidate = ExchangeQueryVersion.publishedCode(
                idSupplier.get(),
                query.queryId(),
                queries.nextVersionNo(appId, query.queryId()),
                definition.sql(),
                definition.dataScope(),
                dataSource.dataSourceId(),
                dataSourceVersion.versionId(),
                dataSourceVersion.contentDigest(),
                contract,
                definition.parameterSchemaJson(),
                definition.outputSchemaJson(),
                definition.maxRows(),
                definition.queryTimeoutSeconds(),
                now, execution
        );
        var matchingVersion = queries.findVersionByDigest(
                appId,
                query.queryId(),
                candidate.contentDigest()
        );
        if (matchingVersion.isPresent()) {
            ExchangeQueryVersion existing = matchingVersion.orElseThrow();
            if (existing.status() == ExchangeVersionStatus.PUBLISHED
                    && existing.versionId().equals(query.currentPublishedVersionId())) {
                return;
            }
            throw ExchangeConfigurationException.stateConflict(
                    "code query digest exists but is not the current published version"
            );
        }
        Long previousVersionId = query.currentPublishedVersionId();
        if (previousVersionId != null) {
            ExchangeQueryVersion current = queries.findAppSharedVersion(appId, previousVersionId)
                    .orElseThrow(ExchangeConfigurationException::concurrentModification);
            ExchangeQueryVersion archived = current.archive(execution, now);
            if (!queries.transitionVersion(
                    appId,
                    archived,
                    ExchangeVersionStatus.PUBLISHED,
                    current.contentDigest()
            )) {
                throw ExchangeConfigurationException.concurrentModification();
            }
        }
        queries.createPublishedCodeVersion(appId, candidate);
        if (!queries.compareAndSetAppSharedCurrentPublishedVersion(
                appId,
                query.queryId(),
                previousVersionId,
                candidate.versionId(),
                now
        )) {
            throw ExchangeConfigurationException.concurrentModification();
        }
    }

}
