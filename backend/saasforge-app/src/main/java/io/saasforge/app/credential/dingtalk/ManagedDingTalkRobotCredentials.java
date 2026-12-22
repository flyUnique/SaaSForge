package io.saasforge.app.credential.dingtalk;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotTarget;
import io.saasforge.notification.application.DingTalkRobotMentionPolicy;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.dingtalk.DingTalkRobotResponse;
import io.saasforge.security.SecurityContext;

import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialAuthority.denied;
import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.Route;
import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.Slot;
import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.owner;

final class ManagedDingTalkRobotCredentials implements DingTalkRobotCredentialPort {
    private final DingTalkRobotCredentialSlots slots;
    private final DingTalkRobotCredentialAuthority authority;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService writes;
    private final CredentialAccessService access;
    private final CurrentCredentialUser users;
    private final Clock clock;
    private final NotificationRepository notifications;

    ManagedDingTalkRobotCredentials(DingTalkRobotCredentialSlots slots, DingTalkRobotCredentialAuthority authority,
            CredentialRepository records, CredentialBindingRepository bindings,
            CredentialBindingService writes, CredentialAccessService access, CurrentCredentialUser users,
            Clock clock, NotificationRepository notifications) {
        this.slots = slots;
        this.authority = authority;
        this.records = records;
        this.bindings = bindings;
        this.writes = writes;
        this.access = access;
        this.users = users;
        this.clock = clock;
        this.notifications = notifications;
    }

    @Override
    public boolean ready(MessageChannelAccount account) {
        return readyPolicy(account) != null;
    }

    @Override
    public NativePolicy readyPolicy(MessageChannelAccount account) {
        return slots.find(owner(account), account.id()).filter(route -> usable(route, Slot.TOKEN)
                && (route.signingId() == null || usable(route, Slot.SIGNING))).map(slots::nativePolicy).orElse(null);
    }

    @Override
    public Configuration configuration(SecurityContext context, MessageChannelAccount account) {
        var owner = owner(account);
        if (!owner.equals(DingTalkRobotCredentialAuthority.owner(context))) return null;
        try {
            var current = authority.requireOwnerRead(context);
            users.requireRecord(current, owner, "read");
        } catch (ApplicationException rejected) {
            if (rejected.errorType() == ErrorType.FORBIDDEN || rejected.errorType() == ErrorType.UNAUTHORIZED
                    || rejected.errorType() == ErrorType.NOT_FOUND) return null;
            throw rejected;
        }
        return slots.find(owner, account.id()).map(route -> new Configuration(route.endpoint().toASCIIString(),
                credentialId(route, Slot.TOKEN), credentialId(route, Slot.SIGNING), route.tokenId(), route.signingId(), route.revision()))
                .orElse(null);
    }

    @Override
    public void configure(SecurityContext context, MessageChannelAccount account, Selection selection) {
        var current = authority.requireMaintainer(context);
        var owner = owner(account);
        if (!owner.equals(DingTalkRobotCredentialAuthority.owner(current))) throw denied();
        users.requireRecord(current, owner, "read");
        authority.lockAccount(owner, account.id());
        URI endpoint;
        try {
            endpoint = DingTalkRobotTarget.publicEndpoint(selection.endpoint());
        } catch (IllegalArgumentException invalid) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "DINGTALK_ROBOT_TARGET_INVALID");
        }
        var before = slots.find(owner, account.id()).orElse(null);
        if ((before == null || !before.endpoint().equals(endpoint)) && !DingTalkRobotTarget.standard(endpoint)) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "DINGTALK_ROBOT_TARGET_NOT_APPROVED");
        }
        var token = before == null ? null : binding(before, Slot.TOKEN).orElse(null);
        var signing = before == null ? null : binding(before, Slot.SIGNING).orElse(null);
        if (before != null && before.endpoint().equals(endpoint)
                && token != null && token.status() == CredentialBinding.Status.ACTIVE && token.credentialId().equals(selection.tokenCredentialId())
                && Objects.equals(signing == null ? null : signing.credentialId(), selection.signingCredentialId())
                && (signing == null || signing.status() == CredentialBinding.Status.ACTIVE)) return;

        var roots = new TreeSet<Long>();
        roots.add(selection.tokenCredentialId());
        if (selection.signingCredentialId() != null) roots.add(selection.signingCredentialId());
        if (token != null) roots.add(token.credentialId());
        if (signing != null) roots.add(signing.credentialId());
        roots.forEach(id -> records.findForUpdate(owner, id).orElseThrow(ManagedDingTalkRobotCredentials::missingCredential));

        if (token != null) unbind(current, before, Slot.TOKEN, token);
        if (signing != null) unbind(current, before, Slot.SIGNING, signing);
        var next = new Route(owner, account.id(), endpoint, before == null ? 1 : Math.addExact(before.revision(), 1), null, null);
        slots.stage(next);
        bind(current, next, Slot.TOKEN, selection.tokenCredentialId());
        if (selection.signingCredentialId() != null) bind(current, next, Slot.SIGNING, selection.signingCredentialId());
    }

    private void unbind(SecurityContext context, Route route, Slot slot, CredentialBinding binding) {
        writes.unbindScoped(context, route.owner(), binding.id(), binding.versionNo());
        if (!slots.detach(route.owner(), route.accountId(), slot, binding.id())) throw denied();
    }

    private void bind(SecurityContext context, Route route, Slot slot, Long credentialId) {
        var binding = writes.bindScoped(context, new BindCredentialCommand(route.owner(), credentialId, route.owner(),
                route.consumer(), slot.purpose, route.policy(slot), slot.scheme, null));
        if (!slots.attach(route, slot, binding.id())) throw denied();
    }

    private boolean usable(Route route, Slot slot) {
        return binding(route, slot).filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .flatMap(binding -> records.find(binding.scope(), binding.credentialId()).filter(root ->
                        root.status() == CredentialStatus.ACTIVE && root.kind() == slot.scheme.kind()
                                && root.policyGeneration() == binding.policyGeneration()
                                && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt())))).isPresent();
    }

    private Long credentialId(Route route, Slot slot) {
        return binding(route, slot).map(CredentialBinding::credentialId).orElse(null);
    }

    private Optional<CredentialBinding> binding(Route route, Slot slot) {
        var id = route.bindingId(slot);
        if (id == null) return Optional.empty();
        return bindings.find(route.owner(), id).filter(value -> route.matches(slot, value));
    }

    @Override
    public DingTalkRobotResponse send(MessageChannelAccount account, SendMessageCommand command,
            NotificationProviderExecution execution, AuthorizedSend operation) {
        if (hasEffect(command)) return DingTalkRobotResponse.unknown();
        try {
            var route = slots.find(owner(account), account.id()).orElseThrow(DingTalkRobotCredentialAuthority::denied);
            var proof = new DingTalkRobotCredentialAuthority.Proof(route, command, execution,
                    DingTalkRobotMentionPolicy.from(account.configPayload()));
            var requests = new ArrayList<CredentialAccessService.MaterialRequest>();
            requests.add(request(proof, Slot.TOKEN));
            if (route.signingId() != null) requests.add(request(proof, Slot.SIGNING));
            try (var bundle = access.openMaterials(List.copyOf(requests))) {
                if (!(bundle.entry(route.tokenId()).material() instanceof CredentialMaterial.ApiKey token)) throw denied();
                byte[] signingKey = null;
                if (route.signingId() != null) {
                    if (!(bundle.entry(route.signingId()).material() instanceof CredentialMaterial.SigningKey signing)
                            || !Slot.SIGNING.scheme.acceptsSigningAlgorithm(signing.algorithm())) throw denied();
                    signingKey = Base64.getDecoder().decode(signing.key());
                }
                try {
                    var permit = bundle.permit();
                    return operation.send(route.endpoint(), token.key(), signingKey, permit.expiresAt(), permit::consume);
                } finally {
                    if (signingKey != null) Arrays.fill(signingKey, (byte) 0);
                }
            }
        } catch (ApplicationException rejected) {
            return hasEffect(command) ? DingTalkRobotResponse.unknown()
                    : DingTalkRobotResponse.rejected("DINGTALK_CREDENTIAL_UNAVAILABLE");
        } catch (RuntimeException unavailable) {
            return hasEffect(command) ? DingTalkRobotResponse.unknown() : DingTalkRobotResponse.unavailable();
        }
    }

    private CredentialAccessService.MaterialRequest request(DingTalkRobotCredentialAuthority.Proof proof, Slot slot) {
        var route = proof.route();
        var binding = binding(route, slot).orElseThrow(DingTalkRobotCredentialAuthority::denied);
        var use = new CredentialUseContext(route.owner(), route.owner(), route.consumer(), slot.purpose, route.policy(slot),
                proof.execution().deadline(), new CredentialExecution.App(proof.execution().context(), proof.reference(), proof),
                binding.bindingGeneration());
        return new CredentialAccessService.MaterialRequest(use, binding.id());
    }

    private boolean hasEffect(SendMessageCommand command) {
        return notifications.dingTalkEffectAdmittedAt(command.tenantId(), command.sourceAppId(), command.deliveryId()).isPresent();
    }

    private static CredentialException missingCredential() {
        return new CredentialException(ErrorType.NOT_FOUND, "DINGTALK_CREDENTIAL_UNAVAILABLE");
    }
}
