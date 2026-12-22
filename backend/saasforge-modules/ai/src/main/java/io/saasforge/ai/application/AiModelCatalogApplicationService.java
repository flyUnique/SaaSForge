package io.saasforge.ai.application;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.adapter.config.PropertiesAiModelProfileRegistry;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiGatewayModelSource;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public class AiModelCatalogApplicationService {
    private static final String GATEWAY_CODE_PREFIX = "gateway-";

    public record GatewaySyncResult(int imported, int skipped) { }

    private final AiModelProfileCatalogRepository repository;
    private final AiProperties properties;
    private final Clock clock;
    public AiModelCatalogApplicationService(AiModelProfileCatalogRepository repository, AiProperties properties, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }
    public AiModelCatalogPage<AiManagedModelProfile> list(SecurityContext context, int pageNo, int pageSize, String search) {
        authorize(context, "ai:model:read", false);
        String query = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        validatePage(pageNo, pageSize);
        return new AiModelCatalogPage<>(repository.search(context.appId(), query, (long) (pageNo - 1) * pageSize, pageSize),
                repository.count(context.appId(), query), pageNo, pageSize);
    }
    public List<AiModelProfile> deploymentDefaults(SecurityContext context) {
        authorize(context, "ai:model:read", false);
        return new PropertiesAiModelProfileRegistry(properties).listAvailable(context.appId());
    }
    public AiModelCatalogPage<AiModelProfile> gatewayModels(SecurityContext context, int pageNo, int pageSize) {
        authorize(context, "ai:model:read", false);
        validatePage(pageNo, pageSize);
        return properties.gatewayModelCatalogKey().map(key -> {
            var items = repository.pageGlobalGatewayModels(key, (long) (pageNo - 1) * pageSize, pageSize)
                    .stream().map(model -> model.settings().toProfile(model.code(), properties.getProvider())).toList();
            return new AiModelCatalogPage<>(items, repository.countGlobalGatewayModels(key), pageNo, pageSize);
        }).orElseGet(() -> new AiModelCatalogPage<>(List.of(), 0L, pageNo, pageSize));
    }

    @Transactional
    public GatewaySyncResult importGatewayModels(SecurityContext context, AiGatewayModelSource.Catalog source) {
        requireGatewaySyncAccess(context);
        String key = properties.gatewayModelCatalogKey().filter(source.gatewayKey()::equals)
                .orElseThrow(AiModelCatalogException::gatewayUnavailable);
        var reservedCodes = new HashSet<String>();
        var presetNames = new HashSet<String>();
        new PropertiesAiModelProfileRegistry(properties).listAvailable(context.appId()).forEach(profile -> {
            reservedCodes.add(profile.code());
            presetNames.add(profile.modelName());
        });
        var ids = source.modelIds().stream().distinct().sorted().toList();
        int imported = 0;
        var now = clock.instant();
        Long actorId = context.actor().actorId();
        for (String modelName : ids) {
            if (modelName.isBlank() || !modelName.equals(modelName.trim()) || modelName.length() > 255
                    || modelName.codePoints().anyMatch(cp -> Character.isISOControl(cp)
                        || cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE)
                    || presetNames.contains(modelName)) continue;
            String code = modelName.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
                    && !modelName.matches(GATEWAY_CODE_PREFIX + "[0-9a-f]{64}")
                    ? modelName : GATEWAY_CODE_PREFIX + Sha256Digests.framed(modelName);
            if (reservedCodes.contains(code)) continue;
            var settings = new AiModelProfileSettings(modelName, 16000, 2000, Set.of(AiInputModality.TEXT), 4096, 8192);
            var model = new AiManagedModelProfile(MybatisPlusIdGenerator.nextId(), null, code, settings,
                    true, 0L, actorId, actorId, now, now, MetadataScope.GLOBAL, key);
            if (repository.insertGlobalGatewayModelIfAbsent(model, revision(model, AiModelProfileRevision.Action.CREATE))) imported++;
        }
        return new GatewaySyncResult(imported, ids.size() - imported);
    }

    public static void requireGatewaySyncAccess(SecurityContext context) {
        authorize(context, "ai:model:write", true);
        if (!context.isSuperAdmin()) throw AiModelCatalogException.denied();
    }
    public AiModelCatalogPage<AiModelProfileRevision> revisions(SecurityContext context, String code, int pageNo, int pageSize) {
        authorize(context, "ai:model:read", false);
        require(context.appId(), code);
        validatePage(pageNo, pageSize);
        return new AiModelCatalogPage<>(repository.revisions(context.appId(), code, (long) (pageNo - 1) * pageSize, pageSize),
                repository.revisionCount(context.appId(), code), pageNo, pageSize);
    }
    @Transactional
    public AiManagedModelProfile create(SecurityContext context, String code, AiModelProfileSettings settings, boolean enabled) {
        authorize(context, "ai:model:write", true);
        if (!enabled) authorize(context, "ai:model:disable", true);
        var now = clock.instant();
        var profile = new AiManagedModelProfile(MybatisPlusIdGenerator.nextId(), context.appId(), code, settings,
                enabled, 0L, context.actor().actorId(), context.actor().actorId(), now, now, MetadataScope.APP, null);
        try { repository.insert(profile, revision(profile, AiModelProfileRevision.Action.CREATE)); }
        catch (DuplicateKeyException exception) {
            throw new AiModelCatalogException(io.saasforge.error.ErrorType.CONFLICT, "AI_MODEL_CODE_EXISTS", "App model code already exists");
        }
        return profile;
    }
    @Transactional
    public AiManagedModelProfile update(SecurityContext context, String code, AiModelProfileSettings settings, boolean enabled, long expectedVersionNo) {
        authorize(context, "ai:model:write", true);
        var current = require(context.appId(), code);
        checkVersion(current, expectedVersionNo);
        if (current.enabled() && !enabled) authorize(context, "ai:model:disable", true);
        if (current.settings().equals(settings) && current.enabled() == enabled) return current;
        return save(current, settings, enabled, context.actor().actorId(), AiModelProfileRevision.Action.UPDATE);
    }
    @Transactional
    public AiManagedModelProfile setEnabled(SecurityContext context, String code, boolean enabled, long expectedVersionNo) {
        authorize(context, enabled ? "ai:model:write" : "ai:model:disable", true);
        var current = require(context.appId(), code);
        checkVersion(current, expectedVersionNo);
        if (current.enabled() == enabled) return current;
        return save(current, current.settings(), enabled, context.actor().actorId(),
                enabled ? AiModelProfileRevision.Action.ENABLE : AiModelProfileRevision.Action.DISABLE);
    }
    private AiManagedModelProfile save(AiManagedModelProfile current, AiModelProfileSettings settings, boolean enabled,
            Long actor, AiModelProfileRevision.Action action) {
        var changed = current.change(settings, enabled, actor, clock.instant());
        if (!repository.update(current.versionNo(), changed, revision(changed, action))) throw AiModelCatalogException.conflict();
        return changed;
    }
    private AiManagedModelProfile require(Long appId, String code) {
        return repository.find(AiManagedModelProfile.requireId(appId, "appId"), AiManagedModelProfile.requireCode(code))
                .orElseThrow(AiModelCatalogException::notFound);
    }
    private static AiModelProfileRevision revision(AiManagedModelProfile profile, AiModelProfileRevision.Action action) {
        return new AiModelProfileRevision(MybatisPlusIdGenerator.nextId(), profile, action, profile.updatedBy(), profile.updatedAt());
    }
    private static void validatePage(int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("invalid page request");
    }
    private static void checkVersion(AiManagedModelProfile current, long expected) {
        if (expected < 0) throw new IllegalArgumentException("expectedVersionNo must not be negative");
        if (current.versionNo() != expected) throw AiModelCatalogException.conflict();
    }
    private static void authorize(SecurityContext context, String permission, boolean write) {
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null || context.actor().actorId() <= 0
                || context.authMethod() != AuthenticationMethod.BEARER || !context.hasPermission(permission)
                || !context.hasDataScope("ai:model", DataScopeType.ALL)
                || write && !"ADMIN".equals(context.tenantContext().tenantType())) throw AiModelCatalogException.denied();
        AiManagedModelProfile.requireId(context.appId(), "appId");
    }
}
