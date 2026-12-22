package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.im.core.ImException;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

final class ImProviderCredentials {
    private final ImProviderRegistry registry;
    private final ImProviderCredentialAuthority authority;
    private final ImApplicationPolicy policy;
    private final ImProviderStore store;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository records;
    private final CredentialBindingService bindingService;
    private final CredentialManagementService management;
    private final CredentialAccessService access;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final Clock clock;

    ImProviderCredentials(ImProviderRegistry registry, ImProviderCredentialAuthority authority, ImApplicationPolicy policy,
            ImProviderStore store, CredentialBindingRepository bindings, CredentialRepository records,
            CredentialBindingService bindingService, CredentialManagementService management, CredentialAccessService access,
            AppContextResolver apps, IamTenantService tenants, Clock clock) {
        this.registry = registry;
        this.authority = authority;
        this.policy = policy;
        this.store = store;
        this.bindings = bindings;
        this.records = records;
        this.bindingService = bindingService;
        this.management = management;
        this.access = access;
        this.apps = apps;
        this.tenants = tenants;
        this.clock = clock;
    }

    static CredentialScope scope(ImProviderStore.Key key) {
        return new CredentialScope(key.scope().sourceAppId(), key.scope().tenantId());
    }

    Map<String, CredentialBinding> selections(ImProviderStore.Connection connection) {
        var selected = new LinkedHashMap<String, CredentialBinding>();
        var owner = scope(connection.key());
        var consumer = ImProviderCredentialPolicy.consumer(connection.key().channelId());
        for (var field : registry.require(connection.provider()).fields(connection.mode())) {
            if (field.secret()) {
                bindings.findActiveConsumer(owner, consumer, ImProviderCredentialPolicy.purpose(field.key()))
                        .ifPresent(binding -> selected.put(field.key(), binding));
            }
        }
        return selected;
    }

    Map<String, String> visibleSelections(SecurityContext context, ImProviderStore.Connection connection) {
        if (!authority.mayRead(context, scope(connection.key()), connection.key().channelId())) { return Map.of(); }
        var visible = new LinkedHashMap<String, String>();
        selections(connection).forEach((field, binding) -> visible.put(field, binding.credentialId().toString()));
        return Map.copyOf(visible);
    }

    Map<String, String> storeEnrollment(SecurityContext context, String provider, Map<String, String> materials) {
        var current = authority.requireManager(context, "credential:record:write", "credential:binding:write",
                "credential:material:use");
        var owner = new CredentialScope(current.appId(), current.tenantId());
        var selected = new LinkedHashMap<String, String>();
        materials.forEach((field, value) -> {
            var credential = management.create(current, new CreateCredentialCommand(owner, "im-" + UUID.randomUUID(),
                    provider + " · " + field, new CredentialMaterial.ApiKey(value), null));
            selected.put(field, credential.id().toString());
        });
        return Map.copyOf(selected);
    }

    void bind(SecurityContext context, ImProviderStore.Connection connection, String field, Long credentialId) {
        var key = connection.key();
        var owner = scope(key);
        bindingService.bindScoped(context, new BindCredentialCommand(owner, credentialId, owner,
                ImProviderCredentialPolicy.consumer(key.channelId()), ImProviderCredentialPolicy.purpose(field),
                policy(connection, field), CredentialAuthenticationScheme.API_KEY, null));
    }

    void unbind(SecurityContext context, CredentialBinding binding) {
        bindingService.unbindScoped(context, binding.scope(), binding.id(), binding.versionNo());
    }

    ImProviderAdapter.Config open(ImProviderStore.Connection connection) {
        var key = connection.key();
        policy.requireOperationalScope(key.scope());
        if (connection.legacyCredentials()) { throw new ImException("IM_PROVIDER_CREDENTIAL_UPGRADE_REQUIRED"); }
        var selected = selections(connection);
        var missing = registry.require(connection.provider()).fields(connection.mode()).stream()
                .anyMatch(field -> field.secret() && field.required() && !selected.containsKey(field.key()));
        if (missing || selected.isEmpty()) { throw new ImException("IM_PROVIDER_CREDENTIAL_DENIED"); }
        var owner = scope(key);
        String reference = "im-provider:" + key.channelId() + ":" + UUID.randomUUID();
        var context = SecurityContext.systemExecution(tenants.requireActiveTenantContext(owner.tenantId()),
                apps.requireAppContext(owner.appId()), reference, reference);
        var execution = new CredentialExecution.App(context, reference, new ImProviderCredentialAuthority.Use(connection, reference));
        var deadline = clock.instant().plusSeconds(30);
        var requests = selected.entrySet().stream().map(entry -> {
            var binding = entry.getValue();
            var use = new CredentialUseContext(owner, owner, ImProviderCredentialPolicy.consumer(key.channelId()),
                    ImProviderCredentialPolicy.purpose(entry.getKey()), policy(connection, entry.getKey()),
                    deadline, execution, binding.bindingGeneration());
            return new CredentialAccessService.MaterialRequest(use, binding.id());
        }).toList();
        try (var opened = access.openMaterials(requests)) {
            opened.permit().consume();
            var materials = new LinkedHashMap<String, String>();
            var roots = new LinkedHashMap<String, CredentialRecord>();
            selected.forEach((field, binding) -> {
                var entry = opened.entry(binding.id());
                if (!(entry.material() instanceof CredentialMaterial.ApiKey keyMaterial)) {
                    throw new ImException("IM_PROVIDER_CREDENTIAL_DENIED");
                }
                materials.put(field, keyMaterial.key());
                roots.put(field, entry.credential());
            });
            if ("yunzhijia".equals(connection.provider())) {
                validateYunzhijiaOrigin(connection, materials.get("send_url"));
            }
            return new ImProviderAdapter.Config(connection.accountId(), connection.mode(), connection.settings(), materials,
                    owner.appId() + ":" + owner.tenantId() + ":" + key.channelId(),
                    () -> requireCurrent(connection, selected, roots));
        } catch (CredentialException unavailable) {
            switch (unavailable.errorType()) {
                case UNAUTHORIZED, FORBIDDEN, NOT_FOUND, BAD_REQUEST, CONFLICT ->
                        throw new ImException("IM_PROVIDER_CREDENTIAL_DENIED");
                default -> throw unavailable;
            }
        }
    }

    private static void validateYunzhijiaOrigin(ImProviderStore.Connection connection, String sendUrl) {
        try {
            var pinned = ImProviderCredentialPolicy.yunzhijiaPinnedOrigin(connection.settings().get(
                    io.saasforge.app.im.provider.east.YunzhijiaImProviderAdapter.SEND_ORIGIN));
            if (ImProviderCredentialPolicy.yunzhijiaOrigin(sendUrl).equals(pinned)) { return; }
        } catch (IllegalArgumentException invalid) {
            throw new ImException("IM_PROVIDER_CREDENTIAL_TARGET_MISMATCH");
        }
        throw new ImException("IM_PROVIDER_CREDENTIAL_TARGET_MISMATCH");
    }

    private void requireCurrent(ImProviderStore.Connection connection, Map<String, CredentialBinding> selected,
            Map<String, CredentialRecord> roots) {
        var owner = scope(connection.key());
        policy.requireOperationalScope(connection.key().scope());
        if (!connection.equals(store.find(connection.key())) || !selected.equals(selections(connection))) {
            throw new ImException("IM_PROVIDER_CONNECTION_STALE");
        }
        for (var pinned : roots.values()) {
            var current = records.find(owner, pinned.id()).orElseThrow(() -> new ImException("IM_PROVIDER_CONNECTION_STALE"));
            if (current.status() != CredentialStatus.ACTIVE || current.currentVersion() != pinned.currentVersion()
                    || current.policyGeneration() != pinned.policyGeneration() || !Objects.equals(current.expiresAt(), pinned.expiresAt())
                    || current.expiresAt() != null && !current.expiresAt().isAfter(clock.instant())) {
                throw new ImException("IM_PROVIDER_CONNECTION_STALE");
            }
        }
    }

    static io.saasforge.credential.core.model.CredentialConsumerPolicy policy(
            ImProviderStore.Connection connection, String field) {
        return ImProviderCredentialPolicy.policy(connection.provider(), connection.mode().name(), connection.accountId(),
                connection.settings(), field);
    }
}
