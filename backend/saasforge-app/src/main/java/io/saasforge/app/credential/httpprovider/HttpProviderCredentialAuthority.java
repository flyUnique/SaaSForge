package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Objects;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;
import static io.saasforge.app.credential.httpprovider.HttpProviderRegistrations.TYPE;

@Component
final class HttpProviderCredentialAuthority implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    static final String RESOURCE = "credential:http-provider";
    static final String READ = RESOURCE + ":read";
    static final String MANAGE = RESOURCE + ":manage";

    record Proof(ProviderHttpCredentials.Request request, HttpProviderExecutions.Identity identity)
            implements CredentialExecution.AppProof { }

    private final HttpProviderRegistrations registrations;
    private final HttpProviderExecutions executions;
    private final HttpProviderDeployment deployment;
    private final CurrentCredentialUser users;
    private final JdbcTemplate jdbc;

    HttpProviderCredentialAuthority(HttpProviderRegistrations registrations, HttpProviderExecutions executions, HttpProviderDeployment deployment,
            CurrentCredentialUser users, JdbcTemplate jdbc) {
        this.registrations = registrations;
        this.executions = executions;
        this.deployment = deployment;
        this.users = users;
        this.jdbc = jdbc;
    }

    @Override public String consumerType() { return TYPE; }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        registrations.lock(command.consumer().id());
        var registration = registrations.find(command.consumer().id(), command.consumerPolicy().revision()).orElseThrow(HttpProviderExecutions::denied);
        requireManager(context, registration.scope());
        if (!registration.scope().equals(command.scope()) || !registration.scope().equals(command.consumerScope())
                || !registration.consumer().equals(command.consumer()) || !registration.purpose().equals(command.purpose())
                || registration.scheme() != command.scheme() || command.fixedMaterialVersion() != null
                || registrations.binding(registration).isPresent()) throw denied();
        return registration.policy();
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        registrations.lock(binding.consumer().id());
        var registration = registrations.findHistorical(binding.consumer().id(), binding.consumerPolicy().revision())
                .orElseThrow(HttpProviderExecutions::denied);
        requireManager(context, registration.scope());
        if (!registration.matches(binding) || !registrations.detach(binding)) throw denied();
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !execution.reference().equals(proof.identity().reference())) throw denied();
        var request = proof.request();
        deployment.requireSelected(request);
        if (!execution.sourceAppId().equals(request.attempt().sourceAppId())
                || !execution.tenantId().equals(request.attempt().tenantId())) throw denied();

        HttpProviderExecutions.Locked owned;
        try {
            owned = executions.lock(request);
        } catch (io.saasforge.agent.application.runtime.AgentRuntimePolicyException
                | io.saasforge.agent.core.session.AgentSessionConflictException | SecurityException rejected) {
            throw denied();
        }
        if (!proof.identity().equals(owned.identity())) throw denied();
        registrations.lock(request.route().id());
        var registration = registrations.find(request.route().id(), request.route().revision()).orElseThrow(HttpProviderExecutions::denied);
        if (!registration.route().equals(request.route()) || !registration.matches(binding)
                || !registration.purpose().equals(context.purpose()) || !registration.scope().equals(context.scope()) || !registration.scope().equals(context.consumerScope())
                || !registration.consumer().equals(context.consumer())
                || registrations.binding(registration).filter(binding.id()::equals).isEmpty()) throw denied();

        if (request.route().protocol() == ProviderHttpCredentials.Protocol.MANAGED_FUNCTION_OPENAI) {
            var owner = registration.scope();
            if (owner.appId() != null && !owner.appId().equals(execution.sourceAppId())
                    || owner.tenantId() != null && !owner.tenantId().equals(execution.tenantId())) throw denied();
        }

        executions.requireRetryAuthority(request, owned.identity());
        return new AppAdmission(registration.policy(), owned.deadline());
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        var proof = (Proof) execution.proof();
        var id = proof.identity();
        var route = proof.request().route();
        if (jdbc.update("""
                insert into http_provider_dispatch(tenant_id,source_app_id,owner_kind,owner_id,attempt_no,execution_ref,job_id,
                    operation,provider_id,provider_revision,binding_id,dispatched_at)
                values (?,?,?,?,?,?,?,?,?,?,?,clock_timestamp()) on conflict do nothing
                """, execution.tenantId(), execution.sourceAppId(), id.kind(), id.id(), id.attempt(), id.reference(), id.jobId(),
                proof.request().operation().name(), route.id(), route.revision(), binding.id()) != 1) throw denied();
    }

    SecurityContext requireManager(SecurityContext context, CredentialScope scope) {
        String prefix = switch (scope.ownerScope()) {
            case TENANT -> "";
            case APP -> "app-";
            case GLOBAL -> "platform-";
        };
        var current = users.require(context, MANAGE, "credential:" + prefix + "binding:write", "credential:" + prefix + "material:use");
        requireOwner(current, scope);
        return current;
    }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope scope, Long providerId) {
        try {
            requireReader(context, scope);
            return registrations.current(providerId).filter(value -> value.scope().equals(scope)).isPresent();
        } catch (io.saasforge.error.ApplicationException denied) {
            return false;
        }
    }

    SecurityContext requireReader(SecurityContext context, CredentialScope scope) {
        var current = users.require(context, READ);
        requireOwner(current, scope);
        return users.requireRecord(current, scope, "read");
    }

    private static void requireOwner(SecurityContext current, CredentialScope scope) {
        if (!current.hasDataScope(RESOURCE, DataScopeType.ALL)) throw denied();
        switch (scope.ownerScope()) {
            case TENANT -> {
                if (!Objects.equals(current.appId(), scope.appId()) || !Objects.equals(current.tenantId(), scope.tenantId())) throw denied();
            }
            case APP -> {
                if (!"ADMIN".equals(current.tenantContext().tenantType()) || !Objects.equals(current.appId(), scope.appId())) throw denied();
            }
            case GLOBAL -> {
                if (!"ADMIN".equals(current.tenantContext().tenantType()) || !current.isSuperAdmin()) throw denied();
            }
        }
    }
}
