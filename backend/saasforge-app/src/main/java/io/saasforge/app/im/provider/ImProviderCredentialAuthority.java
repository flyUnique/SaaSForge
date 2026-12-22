package io.saasforge.app.im.provider;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;
import io.saasforge.error.ApplicationException;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImException;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

final class ImProviderCredentialAuthority implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    record Use(ImProviderStore.Connection connection, String reference) implements CredentialExecution.AppProof { }

    private final ImApplicationPolicy policy;
    private final ImConfigurationRepository channels;
    private final ImProviderStore store;
    private final ImProviderRegistry registry;
    private final CurrentCredentialUser users;
    private final AuthorizationPort authorization;

    ImProviderCredentialAuthority(ImApplicationPolicy policy, ImConfigurationRepository channels, ImProviderStore store,
            ImProviderRegistry registry, CurrentCredentialUser users, AuthorizationPort authorization) {
        this.policy = policy;
        this.channels = channels;
        this.store = store;
        this.registry = registry;
        this.users = users;
        this.authorization = authorization;
    }

    @Override public String consumerType() {
        return ImProviderCredentialPolicy.TYPE;
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        var owner = owner(requireManager(context, "credential:binding:write", "credential:material:use"));
        if (!owner.equals(command.scope()) || !owner.equals(command.consumerScope()) || command.fixedMaterialVersion() != null
                || command.scheme() != CredentialAuthenticationScheme.API_KEY) {
            throw denied();
        }
        return slotPolicy(lock(new ImProviderStore.Key(ImActor.from(context).scope(), command.consumer().id())), command.purpose());
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        var owner = owner(requireManager(context, "credential:binding:write"));
        if (!owner.equals(binding.scope()) || !owner.equals(binding.consumerScope())) {
            throw denied();
        }
        slotPolicy(lock(new ImProviderStore.Key(ImActor.from(context).scope(), binding.consumer().id())), binding.purpose());
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Use use)
                || execution.securityContext().authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                || !use.reference().equals(execution.reference())) {
            throw denied();
        }
        var key = use.connection().key();
        var owner = ImProviderCredentials.scope(key);
        if (!owner.equals(context.scope()) || !owner.equals(context.consumerScope())
                || !ImProviderCredentialPolicy.consumer(key.channelId()).equals(context.consumer())
                || binding.scheme() != CredentialAuthenticationScheme.API_KEY || binding.fixedMaterialVersion() != null) {
            throw denied();
        }
        try {
            policy.requireOperationalScope(key.scope());
        } catch (ImException unavailable) {
            throw denied();
        }
        var current = lock(key);
        var channel = channels.findChannel(key.scope(), key.channelId());
        if (channel.status() != ImChannelStatus.ACTIVE || !current.equals(use.connection())) {
            throw denied();
        }
        return slotPolicy(current, binding.purpose());
    }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId) {
        try {
            var manager = owner(requireManager(context, "credential:record:read"));
            var channel = channels.findChannel(ImActor.from(context).scope(), consumerId);
            return owner.equals(manager) && channel != null && channel.type() == ImChannelType.PROVIDER;
        } catch (ImException denied) {
            return false;
        } catch (ApplicationException denied) {
            return switch (denied.errorType()) {
                case UNAUTHORIZED, FORBIDDEN, NOT_FOUND -> false;
                default -> throw denied;
            };
        }
    }

    SecurityContext requireManager(SecurityContext context, String... permissions) {
        var current = users.require(context, permissions);
        policy.requireConfigurationManager(current);
        for (String permission : permissions) {
            String resource = permission.substring(0, permission.lastIndexOf(':'));
            if (!authorization.authorize(current, new AuthorizationRequest(permission, resource,
                    DataScopeType.ALL, current.tenantId())).isAllowed()) {
                throw denied();
            }
        }
        return current;
    }

    private static CredentialScope owner(SecurityContext current) {
        return new CredentialScope(current.appId(), current.tenantId());
    }

    private ImProviderStore.Connection lock(ImProviderStore.Key key) {
        var channel = channels.lockChannel(key.scope(), key.channelId());
        if (channel == null || channel.type() != ImChannelType.PROVIDER) {
            throw denied();
        }
        var connection = store.find(key);
        if (connection == null) { throw denied(); }
        return connection;
    }

    private CredentialConsumerPolicy slotPolicy(ImProviderStore.Connection connection, String purpose) {
        String field = registry.require(connection.provider()).fields(connection.mode()).stream()
                .filter(ImProviderAdapter.Field::secret).map(ImProviderAdapter.Field::key)
                .filter(key -> ImProviderCredentialPolicy.purpose(key).equals(purpose)).findFirst()
                .orElseThrow(ImProviderCredentialAuthority::denied);
        return ImProviderCredentialPolicy.policy(connection.provider(), connection.mode().name(), connection.accountId(),
                connection.settings(), field);
    }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "IM_PROVIDER_CREDENTIAL_DENIED");
    }
}
