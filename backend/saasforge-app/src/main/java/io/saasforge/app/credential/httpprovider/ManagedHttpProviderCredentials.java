package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.common.http.HttpCredentialEchoGuard;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialUsePermit;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ApplicationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;

@Component
final class ManagedHttpProviderCredentials implements ProviderHttpCredentials {
    private final HttpProviderRegistrations registrations;
    private final HttpProviderExecutions executions;
    private final HttpProviderDeployment deployment;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository credentials;
    private final CredentialAccessService access;
    private final CredentialAdoptionReadiness readiness;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final java.net.http.HttpClient httpClient;

    ManagedHttpProviderCredentials(HttpProviderRegistrations registrations, HttpProviderExecutions executions, HttpProviderDeployment deployment,
            CredentialBindingRepository bindings, CredentialRepository credentials, CredentialAccessService access, CredentialAdoptionReadiness readiness,
            JdbcTemplate jdbc, Clock clock,
            @org.springframework.beans.factory.annotation.Qualifier("managedProviderHttpClient")
            org.springframework.beans.factory.ObjectProvider<java.net.http.HttpClient> clients) {
        this.registrations = registrations;
        this.executions = executions;
        this.deployment = deployment;
        this.bindings = bindings;
        this.credentials = credentials;
        this.access = access;
        this.readiness = readiness;
        this.jdbc = jdbc;
        this.clock = clock;
        this.httpClient = clients.getIfAvailable(ProviderHttpCredentials.super::httpClient);
    }

    @Override public java.net.http.HttpClient httpClient() { return httpClient; }

    @Override
    public void requireAnonymousOcrDeployment() {
        readiness.requireReady(HttpProviderCutover.BATCH, HttpProviderCutover.STAGE, false);
        // Only the verified deployment-wide source can require authentication for this deployment slot.
        if (registrations.hasCutoverSource(HttpProviderCutover.LEGACY_OCR_ID, null)) throw new Denied();
    }

    @Override
    public Route requireRoute(Long id, long revision, Protocol protocol, String code, URI endpoint) {
        if (protocol == Protocol.MANAGED_FUNCTION_OPENAI) requireLocalCutover();
        else readiness.requireReady(HttpProviderCutover.BATCH, HttpProviderCutover.STAGE, false);
        URI exactEndpoint = Route.canonicalEndpoint(protocol, endpoint);
        return registrations.find(id, revision).map(HttpProviderRegistrations.Registration::route)
                .filter(route -> route.protocol() == protocol && route.code().equals(code) && route.endpoint().equals(exactEndpoint))
                .orElseThrow(ProviderHttpCredentials.Denied::new);
    }

    @Override
    public String deploymentRevision(Selection selection, String predecessor, Long sourceAppId, Long tenantId) {
        return deploymentRevision(selection, predecessor, sourceAppId, tenantId, false);
    }

    @Override
    public String agentDeploymentRevision(Selection selection, String predecessor, Long sourceAppId, Long tenantId) {
        return deploymentRevision(selection, predecessor, sourceAppId, tenantId, true);
    }

    private String deploymentRevision(Selection selection, String predecessor, Long sourceAppId, Long tenantId, boolean requireActiveBinding) {
        try {
            boolean lock = requireActiveBinding && TransactionSynchronizationManager.isActualTransactionActive();
            if (lock) registrations.lock(selection.id());
            Route route = selection.resolve(this);
            var registration = registrations.find(route.id(), route.revision())
                    .filter(value -> value.route().equals(route)).orElseThrow(Denied::new);
            boolean permitted = switch (registration.scope().ownerScope()) {
                case GLOBAL -> true;
                case APP -> registration.scope().appId().equals(sourceAppId);
                case TENANT -> registration.scope().appId().equals(sourceAppId) && registration.scope().tenantId().equals(tenantId);
            };
            if (!permitted) throw new Denied();
            var scope = registration.scope();
            var binding = registrations.binding(registration).flatMap(id -> bindings.find(scope, id))
                    .filter(registration::matches).filter(value -> value.status() == CredentialBinding.Status.ACTIVE).orElse(null);
            if (requireActiveBinding) {
                if (binding == null) throw new Denied();
                var record = (lock ? credentials.findForUpdate(scope, binding.credentialId()) : credentials.find(scope, binding.credentialId()))
                        .orElseThrow(Denied::new);
                if (record.status() != CredentialStatus.ACTIVE || record.expiresAt() != null && !record.expiresAt().isAfter(clock.instant())
                        || record.kind() != registration.scheme().kind() || record.policyGeneration() != binding.policyGeneration()) throw new Denied();
            }
            if (route.revision() == 1 && (route.id() == HttpProviderCutover.LEGACY_AI_ID || route.id() == HttpProviderCutover.LEGACY_AGENT_ID)
                    && binding != null && registrations.hasCutoverSource(route.id(), binding.id())) {
                return predecessor;
            }
            String revision = io.saasforge.common.crypto.Sha256Digests.framed(
                    ProviderHttpCredentials.super.deploymentRevision(selection, predecessor, sourceAppId, tenantId),
                    scope.toString(), registration.scheme().name(), registration.policy().securityConfigurationDigest());
            return requireActiveBinding ? io.saasforge.common.crypto.Sha256Digests.framed(revision, binding.id().toString(),
                    Long.toString(binding.bindingGeneration())) : revision;
        } catch (ApplicationException rejected) {
            throw new Denied();
        }
    }

    @Override
    public <T> T use(Request request, Function<Lease, T> action) {
        try {
            if (request.route().protocol() == Protocol.MANAGED_FUNCTION_OPENAI) requireLocalCutover();
            deployment.requireSelected(request);
            var identity = executions.identify(request);
            var route = request.route();
            var registration = registrations.find(route.id(), route.revision())
                    .filter(value -> value.route().equals(route)).orElseThrow(HttpProviderExecutions::denied);
            var scope = registration.scope();
            var binding = registrations.binding(registration).flatMap(id -> bindings.find(scope, id))
                    .filter(registration::matches).orElseThrow(HttpProviderExecutions::denied);
            var context = executions.context(request, identity);
            var execution = new CredentialExecution.App(context, identity.reference(), new HttpProviderCredentialAuthority.Proof(request, identity));
            var deadline = HttpProviderExecutions.earlier(request.attempt().deadline(), clock.instant().plus(request.timeout()));
            var use = new CredentialUseContext(scope, scope, registration.consumer(), registration.purpose(), registration.policy(),
                    deadline, execution, binding.bindingGeneration());
            return access.withMaterial(use, binding.id(), (material, permit) -> {
                String value = switch (material) {
                    case CredentialMaterial.ApiKey key -> key.key();
                    case CredentialMaterial.BearerToken token -> token.token();
                    default -> throw denied();
                };
                boolean bearer = route.protocol() != Protocol.CUSTOM_OCR || material instanceof CredentialMaterial.BearerToken;
                return action.apply(new DispatchLease(request, identity, binding, permit, value, bearer ? "Bearer " + value : value));
            });
        } catch (ApplicationException rejected) {
            throw new Denied();
        }
    }

    private void requireLocalCutover() {
        readiness.requireReady(io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.TYPE,
                io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.STAGE, false);
    }

    private final class DispatchLease implements Lease {
        private final Request request;
        private final HttpProviderExecutions.Identity identity;
        private final CredentialBinding binding;
        private final CredentialUsePermit permit;
        private final String authorization;
        private final HttpCredentialEchoGuard echo;
        private boolean sent;

        private DispatchLease(Request request, HttpProviderExecutions.Identity identity, CredentialBinding binding,
                CredentialUsePermit permit, String value, String authorization) {
            this.request = request;
            this.identity = identity;
            this.binding = binding;
            this.permit = permit;
            this.authorization = authorization;
            this.echo = new HttpCredentialEchoGuard(value);
        }

        @Override public Duration remaining() { return Duration.between(clock.instant(), permit.expiresAt()); }

        @Override
        public String dispatch(URI endpoint, BooleanSupplier cancelled) {
            if (cancelled.getAsBoolean()
                    || !request.route().endpoint().equals(Route.canonicalEndpoint(request.route().protocol(), endpoint))) throw new Denied();
            // Reject header characters before consuming the durable dispatch permit.
            if (authorization.chars().anyMatch(character -> character < 32 || character > 126)) throw new Denied();
            permit.consume();
            if (cancelled.getAsBoolean()) throw new Denied();
            sent = true;
            return authorization;
        }

        @Override
        public void requireNoEcho(String response) { echo.requireNoEcho(response); }

        @Override
        public void delta(String fragment, java.util.function.Consumer<String> listener) { echo.delta(fragment, listener); }

        @Override
        public void finishDeltas(java.util.function.Consumer<String> listener) { echo.finish(listener); }

        @Override
        public void returned() {
            if (!sent || jdbc.update("""
                    update http_provider_dispatch set returned_at=clock_timestamp()
                    where tenant_id=? and source_app_id=? and owner_kind=? and owner_id=? and attempt_no=?
                        and binding_id=? and execution_ref=? and returned_at is null
                    """, request.attempt().tenantId(), request.attempt().sourceAppId(), identity.kind(), identity.id(), identity.attempt(),
                    binding.id(), identity.reference()) != 1) {
                throw new IllegalStateException("HTTP_PROVIDER_RETURN_UNCONFIRMED");
            }
        }
    }
}
