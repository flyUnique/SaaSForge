package io.saasforge.sandbox.application.config;

import io.saasforge.sandbox.core.runtime.SandboxProviderUnavailableException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.core.metadata.SandboxConfigurationJson;
import io.saasforge.sandbox.core.metadata.SandboxTemplateSpec;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.provider.SandboxProviderRouteValidationContext;
import io.saasforge.sandbox.port.SandboxConfigurationConflictException;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProfileDraft;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProfileRow;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteDraft;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteRow;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxTemplateDraft;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxTemplateRow;
import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class SandboxConfigurationService {

    private final SandboxConfigurationRepository repository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final SandboxProviderRegistry providers;
    private final org.springframework.transaction.support.TransactionOperations transactions;
    private final SandboxRouteCredentialMaintenance routeCredentials;

    public SandboxConfigurationService(
            SandboxConfigurationRepository repository,
            Supplier<Long> idSupplier,
            Clock clock,
            SandboxProviderRegistry providers,
            org.springframework.transaction.support.TransactionOperations transactions
    ) {
        this(repository, idSupplier, clock, providers, transactions, SandboxRouteCredentialMaintenance.NONE);
    }

    public SandboxConfigurationService(SandboxConfigurationRepository repository, Supplier<Long> idSupplier, Clock clock,
            SandboxProviderRegistry providers, org.springframework.transaction.support.TransactionOperations transactions,
            SandboxRouteCredentialMaintenance routeCredentials) {
        this.routeCredentials = Objects.requireNonNull(routeCredentials);
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.providers = Objects.requireNonNull(providers, "providers must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    public SandboxConfigCatalogView catalog(long appId) {
        long validatedAppId = requirePositive(appId, "appId");
        return new SandboxConfigCatalogView(
                repository.listTemplates(validatedAppId).stream().map(SandboxTemplateConfigView::from).toList(),
                repository.listProfiles(validatedAppId).stream().map(SandboxProfileConfigView::from).toList(),
                repository.listProviderRoutes(validatedAppId).stream()
                        .map(SandboxProviderRouteConfigView::from)
                        .toList()
        );
    }

    public TemplateDefinition validateTemplateDefinition(PublishTemplateCommand command) {
        PublishTemplateCommand required = Objects.requireNonNull(command, "command must not be null");
        MetadataScope scope = requireScope(required.scope());
        Long appId = scopedAppId(scope, required.appId());
        String code = requireCode(required.code());
        int version = requirePositive(required.version(), "version");
        String templateSnapshot = SandboxTemplateSpec.fromJson(
                requireText(required.templateSnapshot(), "templateSnapshot")
        ).canonicalJson();
        String digest = SandboxConfigurationDigests.templateDigest(scope, appId, code, version, templateSnapshot);
        repository.findTemplate(scope, appId, code, version).ifPresent(existing -> {
            if (!existing.digest().equals(digest)
                    || !existing.templateSnapshot().equals(templateSnapshot)) {
                throw new SandboxConfigurationContentConflictException("template", code, version);
            }
        });
        requireActor(required.actor());
        return new TemplateDefinition(scope, appId, code, version, digest, templateSnapshot, required.enabled());
    }

    public SandboxTemplateConfigView publishTemplate(PublishTemplateCommand command) {
        return transactions.execute(status -> {
            var definition = validateTemplateDefinition(command);
            var actor = requireActor(command.actor());
            var draft = new SandboxTemplateDraft(idSupplier.get(), definition.scope(), definition.appId(), definition.code(),
                    definition.version(), definition.digest(), definition.templateSnapshot(), definition.enabled(), clock.instant(),
                    actor.actorType(), actor.actorId());
            return SandboxTemplateConfigView.from(repository.upsertTemplate(draft, command.expectedVersionNo()));

        });
    }

    public ProfileDefinition validateProfileDefinition(PublishProfileCommand command) {
        PublishProfileCommand required = Objects.requireNonNull(command, "command must not be null");
        MetadataScope scope = requireScope(required.scope());
        Long appId = scopedAppId(scope, required.appId());
        String code = requireCode(required.code());
        int version = requirePositive(required.version(), "version");
        long ttlSeconds = requirePositive(required.ttlSeconds(), "ttlSeconds");
        String digest = SandboxConfigurationDigests.profileDigest(
                scope,
                appId,
                code,
                version,
                ttlSeconds,
                required.networkAllowed(),
                required.backgroundProcessAllowed()
        );
        repository.findProfile(scope, appId, code, version).ifPresent(existing -> {
            if (!existing.digest().equals(digest)
                    || existing.ttlSeconds() != ttlSeconds
                    || existing.networkAllowed() != required.networkAllowed()
                    || existing.backgroundProcessAllowed() != required.backgroundProcessAllowed()) {
                throw new SandboxConfigurationContentConflictException("profile", code, version);
            }
        });
        requireActor(required.actor());
        return new ProfileDefinition(scope, appId, code, version, digest, ttlSeconds, required.networkAllowed(),
                required.backgroundProcessAllowed(), required.enabled());
    }

    public SandboxProfileConfigView publishProfile(PublishProfileCommand command) {
        return transactions.execute(status -> {
            var definition = validateProfileDefinition(command);
            var actor = requireActor(command.actor());
            var draft = new SandboxProfileDraft(idSupplier.get(), definition.scope(), definition.appId(), definition.code(),
                    definition.version(), definition.digest(), definition.ttlSeconds(), definition.networkAllowed(),
                    definition.backgroundProcessAllowed(), definition.enabled(), clock.instant(), actor.actorType(), actor.actorId());
            return SandboxProfileConfigView.from(repository.upsertProfile(draft, command.expectedVersionNo()));

        });
    }

    public ProviderRouteDefinition validateProviderRouteDefinition(PublishProviderRouteCommand command) {
        PublishProviderRouteCommand required = Objects.requireNonNull(command, "command must not be null");
        MetadataScope scope = requireScope(required.scope());
        Long appId = scopedAppId(scope, required.appId());
        String code = requireCode(required.code());
        int version = requirePositive(required.version(), "version");
        MetadataScope templateScope = requireScope(required.templateScope());
        Long templateAppId = scopedAppId(templateScope, required.appId());
        String templateCode = requireCode(required.templateCode());
        int templateVersion = requirePositive(required.templateVersion(), "templateVersion");
        String providerCode = requireText(required.providerCode(), "providerCode");
        String protocolVersion = requireText(required.protocolVersion(), "protocolVersion");
        String routeSnapshot = SandboxConfigurationJson.canonicalize(
                requireText(required.routeSnapshot(), "routeSnapshot")
        );
        var actor = requireActor(required.actor());
        if (required.manager() != null && (!required.appId().equals(required.manager().appId())
                || actor.actorType() != required.manager().actor().actorType()
                || !Objects.equals(actor.actorId(), required.manager().actor().actorId()))) {
            throw new SecurityException("Sandbox route manager identity mismatch");
        }
        SandboxProviderRouteRow existing = repository.findProviderRoute(scope, appId, code, version).orElse(null);
        SandboxTemplateRow template = null;
        String routeDigest;
        if (existing == null) {
            template = requireEnabledTemplate(scope, appId, templateScope, templateAppId, templateCode, templateVersion);
            SandboxProvider provider = requireProvider(providerCode, protocolVersion);
            validateRoute(provider, scope, required.appId(), template, routeSnapshot);
            routeDigest = SandboxConfigurationDigests.providerRouteDigest(
                    scope, appId, code, version, template, providerCode, protocolVersion, routeSnapshot
            );
        } else {
            requireUnchangedRoute(
                    existing,
                    templateScope,
                    templateAppId,
                    templateCode,
                    templateVersion,
                    providerCode,
                    protocolVersion,
                    routeSnapshot,
                    code,
                    version
            );
            routeSnapshot = existing.routeSnapshot();
            routeDigest = existing.routeDigest();
            if (required.enabled()) {
                template = requireEnabledTemplate(
                        scope, appId, templateScope, templateAppId, templateCode, templateVersion
                );
                if (!template.digest().equals(existing.templateDigest())) {
                    throw new SandboxConfigurationContentConflictException("provider route", code, version);
                }
                validateRoute(requireProvider(providerCode, protocolVersion), scope, required.appId(), template,
                        routeSnapshot);
            }
        }
        var definition = new ProviderRouteDefinition(scope, appId, code, version,
                existing == null ? template.scope() : existing.templateScope(),
                existing == null ? template.appId() : existing.templateAppId(),
                existing == null ? template.code() : existing.templateCode(),
                existing == null ? template.version() : existing.templateVersion(),
                existing == null ? template.digest() : existing.templateDigest(),
                providerCode, protocolVersion, routeDigest, routeSnapshot, required.enabled());
        routeCredentials.validate(definition, existing, required.manager(), required.credentialId());
        return definition;
    }

    public SandboxProviderRouteConfigView publishProviderRoute(PublishProviderRouteCommand command) {
        return transactions.execute(status -> {
            if (command.enabled()) {
                var templateScope = requireScope(command.templateScope());
                if (requireScope(command.scope()) == MetadataScope.GLOBAL && templateScope != MetadataScope.GLOBAL) {
                    throw new IllegalArgumentException("GLOBAL route requires a GLOBAL template");
                }
                repository.lockTemplate(templateScope, scopedAppId(templateScope, command.appId()), command.templateCode(), command.templateVersion())
                        .orElseThrow(() -> new IllegalArgumentException("Sandbox route template is unavailable"));
            }
            var definition = validateProviderRouteDefinition(command);
            var actor = requireActor(command.actor());
            var draft = new SandboxProviderRouteDraft(idSupplier.get(), definition.scope(), definition.appId(), definition.code(),
                    definition.version(), definition.templateScope(), definition.templateAppId(), definition.templateCode(),
                    definition.templateVersion(), definition.templateDigest(), definition.providerCode(), definition.protocolVersion(),
                    definition.routeDigest(), definition.routeSnapshot(), definition.enabled(), clock.instant(), actor.actorType(), actor.actorId());
            var saved = repository.upsertProviderRoute(draft, command.expectedVersionNo());
            routeCredentials.attach(saved, command.manager(), command.credentialId());
            return SandboxProviderRouteConfigView.from(saved);

        });
    }

    public record TemplateDefinition(MetadataScope scope, Long appId, String code, int version, String digest,
            String templateSnapshot, boolean enabled) { }
    public record ProfileDefinition(MetadataScope scope, Long appId, String code, int version, String digest,
            long ttlSeconds, boolean networkAllowed, boolean backgroundProcessAllowed, boolean enabled) { }
    public record ProviderRouteDefinition(MetadataScope scope, Long appId, String code, int version,
            MetadataScope templateScope, Long templateAppId, String templateCode, int templateVersion,
            String templateDigest, String providerCode, String protocolVersion, String routeDigest, String routeSnapshot,
            boolean enabled) { }

    private SandboxTemplateRow requireEnabledTemplate(
            MetadataScope routeScope,
            Long routeAppId,
            MetadataScope templateScope,
            Long templateAppId,
            String templateCode,
            int templateVersion
    ) {
        if (routeScope == MetadataScope.GLOBAL && templateScope != MetadataScope.GLOBAL) {
            throw new IllegalArgumentException("GLOBAL 执行路由只能绑定 GLOBAL Template");
        }
        if (routeScope == MetadataScope.APP && templateScope == MetadataScope.APP
                && !Objects.equals(routeAppId, templateAppId)) {
            throw new IllegalArgumentException("APP 执行路由只能绑定同一 App 的 Template");
        }
        SandboxTemplateRow template = repository.findTemplate(
                templateScope, templateAppId, templateCode, templateVersion
        ).orElseThrow(() -> new IllegalArgumentException("绑定的 Sandbox Template 不存在或当前 App 不可见"));
        if (!template.enabled()) {
            throw new IllegalArgumentException("绑定的 Sandbox Template 已禁用");
        }
        return template;
    }

    private static void requireUnchangedRoute(
            SandboxProviderRouteRow existing,
            MetadataScope templateScope,
            Long templateAppId,
            String templateCode,
            int templateVersion,
            String providerCode,
            String protocolVersion,
            String routeSnapshot,
            String code,
            int version
    ) {
        if (existing.templateScope() != templateScope
                || !Objects.equals(existing.templateAppId(), templateAppId)
                || !existing.templateCode().equals(templateCode)
                || existing.templateVersion() != templateVersion
                || !existing.providerCode().equals(providerCode)
                || !existing.protocolVersion().equals(protocolVersion)
                || !SandboxConfigurationJson.equivalent(existing.routeSnapshot(), routeSnapshot)) {
            throw new SandboxConfigurationContentConflictException("provider route", code, version);
        }
    }

    private static void validateRoute(
            SandboxProvider provider,
            MetadataScope routeScope,
            Long sourceAppId,
            SandboxTemplateRow template,
            String routeSnapshot
    ) {
        SandboxProviderRouteValidationContext context = validationContext(routeScope, sourceAppId, template);
        if (!provider.allowedRouteScopes().contains(routeScope)) {
            throw new IllegalArgumentException(provider.providerCode() + " Provider 不允许 " + routeScope + " 执行路由");
        }
        provider.validateRouteConfiguration(context, routeSnapshot);
    }

    public List<ProviderView> providers() {
        return providers.listRegistered().stream().map(binding -> new ProviderView(binding.providerCode(),
                binding.protocolVersion(),
                binding.provider().allowedRouteScopes().stream().map(Enum::name).sorted().toList(),
                binding.provider().routeFields(), binding.provider().initialRouteSnapshot(),
                binding.provider().conformanceDeclaration().supportedOperations().stream()
                        .map(Enum::name).sorted().toList())).toList();
    }

    public String providerDeclarationDigest(String providerCode, String protocolVersion) {
        return io.saasforge.sandbox.core.metadata.SandboxProviderDefinitionDigest.digest(providers.require(providerCode, protocolVersion));
    }

    public Long selectCredentialFromPublishedRoute(io.saasforge.security.SecurityContext manager,
            MetadataScope scope, Long routeId, String provider, String protocol, String snapshot, boolean lock) {
        return routeCredentials.selectFromPublishedRoute(manager, scope, routeId, provider, protocol,
                SandboxConfigurationJson.canonicalize(snapshot), lock);
    }

    public RouteCheckResult checkRoute(
            SandboxRuntimeScope runtimeScope,
            MetadataScope routeScope,
            MetadataScope templateScope,
            String templateCode,
            int templateVersion,
            String providerCode,
            String protocolVersion,
            String routeSnapshot,
            boolean testConnection
    ) {
        return checkRoute(runtimeScope, routeScope, templateScope, templateCode, templateVersion, providerCode,
                protocolVersion, routeSnapshot, testConnection, null, null, null);
    }

    public RouteCheckResult checkRoute(SandboxRuntimeScope runtimeScope, MetadataScope routeScope, MetadataScope templateScope,
            String templateCode, int templateVersion, String providerCode, String protocolVersion,
            String routeSnapshot, boolean testConnection, io.saasforge.security.SecurityContext manager,
            Long credentialId, Long routeId) {
        try {
            MetadataScope requiredRouteScope = requireScope(routeScope);
            MetadataScope requiredTemplateScope = requireScope(templateScope);
            Long routeAppId = scopedAppId(requiredRouteScope, runtimeScope.sourceAppId());
            Long templateAppId = scopedAppId(requiredTemplateScope, runtimeScope.sourceAppId());
            SandboxTemplateRow template = requireEnabledTemplate(
                    requiredRouteScope,
                    routeAppId,
                    requiredTemplateScope,
                    templateAppId,
                    requireCode(templateCode),
                    requirePositive(templateVersion, "templateVersion")
            );
            String normalizedSnapshot = SandboxConfigurationJson.canonicalize(routeSnapshot);
            var provider = requireProvider(providerCode, protocolVersion);
            validateRoute(provider, requiredRouteScope, runtimeScope.sourceAppId(), template, normalizedSnapshot);
            var candidate = manager == null ? null : new io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate(
                    manager, routeScope, template.digest(), normalizedSnapshot, protocolVersion, credentialId, routeId, clock.instant().plusSeconds(10));
            if (candidate != null) routeCredentials.validateCandidate(providerCode, protocolVersion, candidate);
            if (!testConnection) {
                return new RouteCheckResult(true, null, "配置校验通过");
            }
            var health = candidate == null ? provider.testConnection(runtimeScope, normalizedSnapshot)
                    : provider.testConnection(candidate);
            return new RouteCheckResult(true, health.healthy(), health.safeMessage());
        } catch (IllegalArgumentException | IllegalStateException | SecurityException exception) {
            return new RouteCheckResult(false, testConnection ? false : null, exception.getMessage());
        }
    }

    private SandboxProvider requireProvider(String code, String protocol) {
        try {
            return providers.require(code, protocol).provider();
        } catch (SandboxProviderUnavailableException exception) {
            throw new IllegalArgumentException("Provider 未启用或协议版本不匹配");
        }
    }

    private static SandboxProviderRouteValidationContext validationContext(
            MetadataScope routeScope,
            Long sourceAppId,
            SandboxTemplateRow template
    ) {
        return new SandboxProviderRouteValidationContext(
                routeScope,
                requirePositive(sourceAppId, "sourceAppId"),
                template.scope(),
                template.appId(),
                template.code(),
                template.version(),
                template.digest(),
                SandboxTemplateSpec.fromJson(template.templateSnapshot())
        );
    }

    public record ProviderView(String providerCode, String protocolVersion, List<String> allowedScopes,
            List<SandboxProvider.RouteField> routeFields,
            String initialRouteSnapshot, List<String> supportedOperations) { }

    public record RouteCheckResult(boolean valid, Boolean healthy, String safeMessage) { }

    private static MetadataScope requireScope(MetadataScope scope) {
        return Objects.requireNonNull(scope, "scope must not be null");
    }

    private static Long scopedAppId(MetadataScope scope, Long appId) {
        if (requireScope(scope) == MetadataScope.GLOBAL) {
            return null;
        }
        return requirePositive(appId, "appId");
    }

    private static SandboxConfigActor requireActor(SandboxConfigActor actor) {
        SandboxConfigActor required = Objects.requireNonNull(actor, "actor must not be null");
        if (required.actorType() != PrincipalType.SYS_USER
                || required.actorId() == null
                || required.actorId() <= 0) {
            throw new IllegalArgumentException("sandbox config actor must be a SYS_USER with a positive id");
        }
        return required;
    }

    private static long requirePositive(long value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static int requirePositive(int value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static String requireCode(String value) {
        String code = requireText(value, "code");
        if (!code.matches("^[a-zA-Z][a-zA-Z0-9._-]*$")) {
            throw new IllegalArgumentException("code must start with a letter and contain only letters, digits, dots, underscores or hyphens");
        }
        return code;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " must not have surrounding whitespace");
        }
        return value;
    }

    public record SandboxConfigActor(PrincipalType actorType, Long actorId) {
    }

    public record PublishTemplateCommand(
            Long appId,
            MetadataScope scope,
            String code,
            int version,
            String templateSnapshot,
            boolean enabled,
            Long expectedVersionNo,
            SandboxConfigActor actor
    ) {
    }

    public record PublishProfileCommand(
            Long appId,
            MetadataScope scope,
            String code,
            int version,
            long ttlSeconds,
            boolean networkAllowed,
            boolean backgroundProcessAllowed,
            boolean enabled,
            Long expectedVersionNo,
            SandboxConfigActor actor
    ) {
    }

    public record PublishProviderRouteCommand(
            Long appId,
            MetadataScope scope,
            String code,
            int version,
            MetadataScope templateScope,
            String templateCode,
            int templateVersion,
            String providerCode,
            String protocolVersion,
            String routeSnapshot,
            boolean enabled,
            Long expectedVersionNo,
            SandboxConfigActor actor,
            io.saasforge.security.SecurityContext manager,
            Long credentialId
    ) {
        public PublishProviderRouteCommand(Long appId, MetadataScope scope, String code, int version,
                MetadataScope templateScope, String templateCode, int templateVersion, String providerCode,
                String protocolVersion, String routeSnapshot, boolean enabled, Long expectedVersionNo, SandboxConfigActor actor) {
            this(appId, scope, code, version, templateScope, templateCode, templateVersion, providerCode, protocolVersion,
                    routeSnapshot, enabled, expectedVersionNo, actor, null, null);
        }
    }

    public record SandboxConfigCatalogView(
            List<SandboxTemplateConfigView> templates,
            List<SandboxProfileConfigView> profiles,
            List<SandboxProviderRouteConfigView> providerRoutes
    ) {

        public SandboxConfigCatalogView {
            templates = List.copyOf(Objects.requireNonNull(templates, "templates must not be null"));
            profiles = List.copyOf(Objects.requireNonNull(profiles, "profiles must not be null"));
            providerRoutes = List.copyOf(Objects.requireNonNull(providerRoutes, "providerRoutes must not be null"));
        }
    }

    public record SandboxTemplateConfigView(
            Long id,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") MetadataScope scope,
            Long appId,
            String code,
            int version,
            String digest,
            String templateSnapshot,
            boolean enabled,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            PrincipalType createdByType,
            Long createdById,
            PrincipalType updatedByType,
            Long updatedById
    ) {

        private static SandboxTemplateConfigView from(SandboxTemplateRow row) {
            return new SandboxTemplateConfigView(
                    row.id(),
                    row.scope(),
                    row.appId(),
                    row.code(),
                    row.version(),
                    row.digest(),
                    row.templateSnapshot(),
                    row.enabled(),
                    row.publishedAt(),
                    row.createdAt(),
                    row.updatedAt(),
                    row.versionNo(),
                    row.createdByType(),
                    row.createdById(),
                    row.updatedByType(),
                    row.updatedById()
            );
        }
    }

    public record SandboxProfileConfigView(
            Long id,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") MetadataScope scope,
            Long appId,
            String code,
            int version,
            String digest,
            long ttlSeconds,
            boolean networkAllowed,
            boolean backgroundProcessAllowed,
            boolean enabled,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            PrincipalType createdByType,
            Long createdById,
            PrincipalType updatedByType,
            Long updatedById
    ) {

        private static SandboxProfileConfigView from(SandboxProfileRow row) {
            return new SandboxProfileConfigView(
                    row.id(),
                    row.scope(),
                    row.appId(),
                    row.code(),
                    row.version(),
                    row.digest(),
                    row.ttlSeconds(),
                    row.networkAllowed(),
                    row.backgroundProcessAllowed(),
                    row.enabled(),
                    row.publishedAt(),
                    row.createdAt(),
                    row.updatedAt(),
                    row.versionNo(),
                    row.createdByType(),
                    row.createdById(),
                    row.updatedByType(),
                    row.updatedById()
            );
        }
    }

    public record SandboxProviderRouteConfigView(
            Long id,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") MetadataScope scope,
            Long appId,
            String code,
            int version,
            MetadataScope templateScope,
            Long templateAppId,
            String templateCode,
            int templateVersion,
            String templateDigest,
            String providerCode,
            String protocolVersion,
            String routeDigest,
            String routeSnapshot,
            boolean enabled,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            PrincipalType createdByType,
            Long createdById,
            PrincipalType updatedByType,
            Long updatedById
    ) {

        private static SandboxProviderRouteConfigView from(SandboxProviderRouteRow row) {
            return new SandboxProviderRouteConfigView(
                    row.id(),
                    row.scope(),
                    row.appId(),
                    row.code(),
                    row.version(),
                    row.templateScope(),
                    row.templateAppId(),
                    row.templateCode(),
                    row.templateVersion(),
                    row.templateDigest(),
                    row.providerCode(),
                    row.protocolVersion(),
                    row.routeDigest(),
                    row.routeSnapshot(),
                    row.enabled(),
                    row.publishedAt(),
                    row.createdAt(),
                    row.updatedAt(),
                    row.versionNo(),
                    row.createdByType(),
                    row.createdById(),
                    row.updatedByType(),
                    row.updatedById()
            );
        }
    }
}
