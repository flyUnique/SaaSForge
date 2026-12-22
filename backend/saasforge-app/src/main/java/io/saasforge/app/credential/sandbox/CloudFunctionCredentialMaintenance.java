package io.saasforge.app.credential.sandbox;

import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.Plane;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.ProbeOwner;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.Slot;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.managedfunction.application.ConfiguredManagedFunctionControlPlaneProfileResolver;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;
import io.saasforge.sandbox.cloudfunction.CloudFunctionSandboxProvider;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.ProviderRouteDefinition;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBindingCodec;
import io.saasforge.sandbox.core.metadata.SandboxConfigurationJson;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteRow;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

import static io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.PROVIDER;
import static io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.denied;

final class CloudFunctionCredentialMaintenance {
    private final JdbcTemplate jdbc;
    private final CloudFunctionCredentialSlots slots;
    private final SandboxControlRoutes routes;
    private final ManagedCloudFunctionCredentials authority;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final ObjectProvider<CredentialBindingService> bindingService;
    private final ManagedFunctionProperties properties;
    private final ObjectProvider<ManagedFunctionRouteRepository> functions;
    private final Clock clock;
    private final ObjectProvider<ManagedFunctionSessionControllerRegistry> controllers;

    CloudFunctionCredentialMaintenance(JdbcTemplate jdbc, CloudFunctionCredentialSlots slots, SandboxControlRoutes routes,
            ManagedCloudFunctionCredentials authority, CredentialRepository records, CredentialBindingRepository bindings,
            ObjectProvider<CredentialBindingService> bindingService, ManagedFunctionProperties properties,
            ObjectProvider<ManagedFunctionRouteRepository> functions, Clock clock,
            ObjectProvider<ManagedFunctionSessionControllerRegistry> controllers) {
        this.jdbc = jdbc;
        this.slots = slots;
        this.routes = routes;
        this.authority = authority;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.properties = properties;
        this.functions = functions;
        this.clock = clock;
        this.controllers = controllers;
    }

    public void validate(ProviderRouteDefinition definition, SandboxProviderRouteRow existing, SecurityContext manager, Long runtimeId) {
        var owner = owner(definition.scope(), definition.appId(), manager);
        if (!definition.enabled() && runtimeId == null) {
            authority.requirePublicationManager(manager, owner);
            return;
        }
        authority.requireManager(manager, owner, true);
        var fields = CloudFunctionCredentialSlots.fields(definition.routeSnapshot());
        for (var target : targets(owner, fields.get("functionCode"), false)) {
            var control = existing == null ? null : slots.find(owner.appId(), existing.id(), fields.get("functionCode"),
                    target, Plane.CONTROL, false).orElse(null);
            var selected = control == null ? configured(owner, target) : null;
            if (selected != null) requireCredential(owner, selected.getCredentialId(), Plane.CONTROL);
            var profile = control == null
                    ? new ConfiguredManagedFunctionControlPlaneProfileResolver(properties.controlPlaneProfiles()).require(target)
                    : control.profile();
            String account = control == null ? selected.getAccountId() : control.accountId();
            requireCapabilities(target, profile, account);
            if (existing == null || runtimeId != null) requireCredential(owner, runtimeId, Plane.RUNTIME);
        }
    }

    public void attach(SandboxProviderRouteRow saved, SecurityContext manager, Long runtimeId) {
        if (!saved.enabled() && runtimeId == null) return;
        var owner = owner(saved.scope(), saved.appId(), manager);
        authority.requireManager(manager, owner, true);
        var route = routes.route(owner, saved.id(), true).orElseThrow(CloudFunctionCredentialSlots::denied);
        var fields = CloudFunctionCredentialSlots.fields(route.snapshot());
        String function = fields.get("functionCode");
        var targets = targets(owner, function, true);
        for (var target : targets) {
            var control = slots.find(owner.appId(), route.id(), function, target, Plane.CONTROL, true);
            if (control.isPresent()) {
                requireAttached(control.orElseThrow(), null);
            } else {
                var selected = configured(owner, target);
                var profile = new ConfiguredManagedFunctionControlPlaneProfileResolver(properties.controlPlaneProfiles()).require(target);
                requireCapabilities(target, profile, selected.getAccountId());
                bind(manager, new Slot(MybatisPlusIdGenerator.nextId(), owner.appId(), route.id(), route.digest(), function,
                        target, Plane.CONTROL, profile, selected.getAccountId(), profile.credentialReference(),
                        selected.getCredentialId(), null));
            }
            var runtime = slots.find(owner.appId(), route.id(), function, target, Plane.RUNTIME, true);
            if (runtime.isPresent()) {
                requireAttached(runtime.orElseThrow(), runtimeId);
            } else {
                bind(manager, new Slot(MybatisPlusIdGenerator.nextId(), owner.appId(), route.id(), route.digest(), function,
                        target, Plane.RUNTIME, null, null, fields.get("runtimeCredentialReference"), runtimeId, null));
            }
        }
        if (saved.enabled()) slots.freezePublication(owner.appId(), route.id(), route.digest(), saved.versionNo(), targets);
    }

    public void validateCandidate(String provider, String protocol, Candidate candidate) {
        var owner = owner(candidate.routeScope(), candidate.manager().appId(), candidate.manager());
        authority.requireManager(candidate.manager(), owner, true);
        if (candidate.routeId() != null) {
            var id = selectFromPublishedRoute(candidate.manager(), candidate.routeScope(), candidate.routeId(),
                    provider, protocol, candidate.snapshot(), false);
            if (candidate.credentialId() != null && !candidate.credentialId().equals(id)) throw denied();
        } else {
            var fields = CloudFunctionCredentialSlots.fields(candidate.snapshot());
            for (var target : targets(owner, fields.get("functionCode"), false)) {
                requireCredential(owner, configured(owner, target).getCredentialId(), Plane.CONTROL);
            }
            requireCredential(owner, candidate.credentialId(), Plane.RUNTIME);
        }
    }

    Slot draftControl(Candidate candidate, ManagedFunctionRouteBinding binding, String digest) {
        var manager = candidate.manager();
        var owner = requirePublishedTarget(candidate, binding, false);
        var target = binding.target();
        var selected = configured(owner, target);
        var profile = new ConfiguredManagedFunctionControlPlaneProfileResolver(properties.controlPlaneProfiles()).require(target);
        var probe = new ProbeOwner(manager.tenantId(), manager.actor().actorId(), manager.sessionId(), candidate.deadline());
        return new Slot(MybatisPlusIdGenerator.nextId(), owner.appId(), null, digest, binding.functionCode(),
                target, Plane.CONTROL, profile, selected.getAccountId(), profile.credentialReference(),
                selected.getCredentialId(), null, MetadataScope.APP, probe);
    }

    CredentialScope requirePublishedTarget(Candidate candidate, ManagedFunctionRouteBinding binding, boolean lock) {
        var owner = owner(candidate.routeScope(), candidate.manager().appId(), candidate.manager());
        if (!ManagedFunctionRouteReference.app(owner.appId()).equals(binding.routeReference())
                || !binding.functionCode().equals(CloudFunctionCredentialSlots.fields(candidate.snapshot()).get("functionCode"))
                || !targets(owner, binding.functionCode(), lock).contains(binding.target())) throw denied();
        return owner;
    }

    void recoverExpiredDrafts(SecurityContext manager, Slot draft) {
        for (var slot : slots.expiredProbes(draft, clock.instant())) {
            bindings.find(slot.credentialOwner(), slot.bindingId()).filter(slot::matches).ifPresent(binding -> retireDraft(manager, binding));
        }
    }

    void retireDraft(SecurityContext manager, CredentialBinding binding) {
        try {
            bindingService.getObject().unbindScoped(manager, binding.scope(), binding.id(), binding.versionNo());
        } catch (io.saasforge.error.ApplicationException unavailable) {
            // A concurrent session or binding revocation leaves the candidate unusable at its original deadline.
        }
    }

    public Long selectFromPublishedRoute(SecurityContext manager, MetadataScope scope, Long routeId, String provider,
            String protocol, String snapshot, boolean lock) {
        if (routeId == null) return null;
        var owner = owner(scope, manager.appId(), manager);
        authority.requireManager(manager, owner, true);
        var route = routes.route(owner, routeId, lock).filter(row -> PROVIDER.equals(provider)
                && row.enabled() && row.provider().equals(provider) && row.protocol().equals(protocol)
                && SandboxConfigurationJson.equivalent(snapshot, row.snapshot())).orElseThrow(CloudFunctionCredentialSlots::denied);
        String function = CloudFunctionCredentialSlots.fields(snapshot).get("functionCode");
        var ids = targets(owner, function, lock).stream().map(target -> {
            if (!slots.publishedTarget(owner.appId(), route.id(), route.digest(), target)) throw denied();
            return slots.find(owner.appId(), route.id(), function, target, Plane.RUNTIME, lock)
                    .filter(slot -> slot.matches(route, function, target))
                    .map(slot -> requireAttached(slot, null)).orElseThrow(CloudFunctionCredentialSlots::denied);
        }).distinct().toList();
        if (ids.size() != 1) throw denied();
        return ids.getFirst();
    }

    private List<ManagedFunctionTargetSnapshot> targets(CredentialScope owner, String code, boolean lock) {
        if (lock) jdbc.query("""
                select id from managed_function_route where function_code=?
                    and ((metadata_scope='APP' and app_id=?) or (metadata_scope='GLOBAL' and app_id is null))
                order by id for share
                """, rows -> { }, code, owner.appId());
        var route = functions.getObject().findByAppIdAndFunctionCode(owner.appId(), code)
                .orElseThrow(CloudFunctionCredentialSlots::denied);
        var targets = route.targets().stream()
                .filter(target -> target.enabled() && target.weight() > 0 && target.invocationMode() == InvocationMode.SYNC).toList();
        if (targets.isEmpty()) throw denied();
        for (var target : targets) {
            CloudFunctionProviderBindingCodec.validateTarget(new ManagedFunctionRouteBinding(
                    ManagedFunctionRouteReference.app(owner.appId()), code, "configuration", route.routeConfigVersion(), target, "configuration"));
        }
        return targets;
    }

    private ManagedFunctionProperties.ControlPlaneProperties configured(CredentialScope owner, ManagedFunctionTargetSnapshot target) {
        var configuration = properties.getControlPlanes().get(target.controlPlaneProfileCode());
        if (configuration == null || !owner.appId().equals(configuration.getSourceAppId())) throw denied();
        return configuration;
    }

    private CredentialRecord requireCredential(CredentialScope owner, Long id, Plane plane) {
        if (id == null || id <= 0) throw denied();
        return records.find(owner, id).filter(root -> root.kind() == plane.scheme().kind() && root.status() == CredentialStatus.ACTIVE
                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt())))
                .orElseThrow(CloudFunctionCredentialSlots::denied);
    }

    private Long requireAttached(Slot slot, Long requested) {
        if (requested != null && !Objects.equals(requested, slot.credentialId()) || slot.bindingId() == null) throw denied();
        bindings.find(slot.credentialOwner(), slot.bindingId()).filter(slot::matches)
                .filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE).orElseThrow(CloudFunctionCredentialSlots::denied);
        requireCredential(slot.credentialOwner(), slot.credentialId(), slot.plane());
        return slot.credentialId();
    }

    Slot bind(SecurityContext manager, Slot slot) {
        var root = requireCredential(slot.credentialOwner(), slot.credentialId(), slot.plane());
        slots.stage(slot);
        var binding = bindingService.getObject().bindScoped(manager, new BindCredentialCommand(slot.owner(), root.id(), slot.owner(),
                slot.consumer(), slot.plane().purpose(), slot.policy(), slot.plane().scheme(),
                slot.probeOwner() == null ? root.currentVersion() : null));
        slots.connect(slot, binding);
        return slots.find(slot.owner(), slot.id(), false).orElseThrow(CloudFunctionCredentialSlots::denied);
    }

    private void requireCapabilities(ManagedFunctionTargetSnapshot target, ManagedFunctionControlPlaneProfile profile, String account) {
        if (!profile.allowsAccount(account)) throw denied();
        CloudFunctionSandboxProvider.requireCapabilities(controllers.getObject().require(target)
                .capabilities(target, new ProfileValidation(profile, account)));
    }

    private record ProfileValidation(ManagedFunctionControlPlaneProfile profile, String accountId) implements ManagedFunctionSessionAuthority {
        @Override public <T> T use(Action action, ManagedFunctionTargetSnapshot target, String sessionId, WireAction<T> wire) {
            throw denied();
        }
    }

    private static CredentialScope owner(MetadataScope scope, Long appId, SecurityContext manager) {
        if (scope != MetadataScope.APP || manager == null || !manager.appId().equals(appId)) throw denied();
        return CredentialScope.app(appId);
    }
}
