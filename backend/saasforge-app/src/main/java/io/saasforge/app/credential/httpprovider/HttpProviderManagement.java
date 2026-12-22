package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.common.http.ProviderHttpCredentials.Protocol;
import io.saasforge.common.http.ProviderHttpCredentials.Route;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;

@Service
final class HttpProviderManagement {
    record HttpProviderView(String id, String revision, MetadataScope ownerScope, Protocol protocol, String providerCode,
            String endpoint, CredentialAuthenticationScheme scheme, String credentialId, String bindingId, String bindingVersion,
            boolean canChange) { }

    private final HttpProviderRegistrations registrations;
    private final HttpProviderCredentialAuthority authority;
    private final CredentialAdoptionReadiness readiness;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final CredentialUnitOfWork transactions;

    HttpProviderManagement(HttpProviderRegistrations registrations, HttpProviderCredentialAuthority authority,
            CredentialAdoptionReadiness readiness, CredentialBindingRepository bindings, CredentialBindingService bindingService,
            CredentialUnitOfWork transactions) {
        this.registrations = registrations;
        this.authority = authority;
        this.readiness = readiness;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.transactions = transactions;
    }

    List<HttpProviderView> list(SecurityContext context, MetadataScope owner) {
        var scope = scope(context, owner);
        var current = authority.requireReader(context, scope);
        requireReady();
        return registrations.list(scope).stream()
                .map(registration -> view(current, registration)).toList();
    }

    HttpProviderView create(SecurityContext context, MetadataScope owner, Protocol protocol, String code, String endpoint,
            CredentialAuthenticationScheme scheme) {
        var scope = scope(context, owner);
        var current = authority.requireManager(authority.requireReader(context, scope), scope);
        requireReady();
        Long id = io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
        var registration = registration(id, 1, new MetadataOwner(owner, scope.appId(), scope.tenantId()), protocol, code, endpoint, scheme);
        insert(current, registration);
        return view(current, registration);
    }

    HttpProviderView revise(SecurityContext context, MetadataScope owner, Long id, long expectedRevision, String endpoint,
            CredentialAuthenticationScheme scheme) {
        var scope = scope(context, owner);
        var current = authority.requireManager(authority.requireReader(context, scope), scope);
        requireReady();
        var next = transactions.required(() -> {
            registrations.lockOwner(scope);
            registrations.lock(id);
            var original = registrations.find(id, expectedRevision).filter(value -> value.scope().equals(scope))
                    .orElseThrow(HttpProviderExecutions::denied);
            var route = original.route();
            var changed = registration(id, Math.addExact(expectedRevision, 1L), route.owner(),
                    route.protocol(), route.code(), endpoint, scheme);
            if (route.endpoint().equals(changed.route().endpoint()) && original.scheme() == changed.scheme()) return original;
            registrations.binding(original).ifPresent(bindingId -> {
                var binding = bindings.find(scope, bindingId).filter(original::matches).orElseThrow(HttpProviderExecutions::denied);
                bindingService.unbindScoped(current, scope, binding.id(), binding.versionNo());
            });
            insert(current, changed);
            return changed;
        });
        return view(current, next);
    }

    private void insert(SecurityContext context, HttpProviderRegistrations.Registration registration) {
        try {
            transactions.required(() -> {
                registrations.lockOwner(registration.scope());
                registrations.lock(registration.route().id());
                var current = authority.requireManager(context, registration.scope());
                registrations.insert(registration, current.actor().actorId(), null);
                return null;
            });
        } catch (org.springframework.dao.DuplicateKeyException conflict) {
            throw new io.saasforge.credential.core.service.CredentialException(
                    io.saasforge.error.ErrorType.CONFLICT, "HTTP_PROVIDER_REGISTRATION_CONFLICT");
        }
    }

    private static HttpProviderRegistrations.Registration registration(Long id, long revision, MetadataOwner owner,
            Protocol protocol, String code, String endpoint, CredentialAuthenticationScheme scheme) {
        try {
            var route = new Route(id, revision, owner, protocol, code, URI.create(endpoint));
            if (!"https".equals(route.endpoint().getScheme())
                    || protocol == Protocol.CUSTOM_OCR && !"custom-http".equals(code)
                    || protocol == Protocol.OPENAI_COMPATIBLE_MODELS
                        && (owner.scope() != MetadataScope.GLOBAL || !route.endpoint().getRawPath().endsWith("/models"))) {
                throw new IllegalArgumentException();
            }
            return new HttpProviderRegistrations.Registration(route, scheme);
        } catch (IllegalArgumentException invalid) {
            throw new io.saasforge.credential.core.service.CredentialException(
                    io.saasforge.error.ErrorType.BAD_REQUEST, "HTTP_PROVIDER_REGISTRATION_INVALID");
        }
    }

    HttpProviderView bind(SecurityContext context, MetadataScope owner, Long id, long revision, Long credentialId) {
        var scope = scope(context, owner);
        var current = authority.requireManager(authority.requireReader(context, scope), scope);
        requireReady();
        var registration = registrations.find(id, revision).filter(value -> value.scope().equals(scope))
                .orElseThrow(HttpProviderExecutions::denied);
        transactions.required(() -> {
            var binding = bindingService.bindScoped(current, new BindCredentialCommand(scope, credentialId, scope,
                    registration.consumer(), registration.purpose(), registration.policy(), registration.scheme(), null));
            registrations.attach(registration, binding);
            return null;
        });
        return view(current, registration);
    }

    void unbind(SecurityContext context, MetadataScope owner, Long id, long version) {
        var scope = scope(context, owner);
        var current = authority.requireManager(authority.requireReader(context, scope), scope);
        requireReady();
        var binding = bindings.find(scope, id).filter(value -> HttpProviderRegistrations.TYPE.equals(value.consumer().type()))
                .orElseThrow(HttpProviderExecutions::denied);
        bindingService.unbindScoped(current, scope, binding.id(), version);
    }

    private void requireReady() {
        readiness.requireReady(HttpProviderCutover.BATCH, HttpProviderCutover.STAGE, false);
    }

    private HttpProviderView view(SecurityContext current, HttpProviderRegistrations.Registration registration) {
        var route = registration.route();
        Optional<CredentialBinding> binding = registrations.binding(registration).flatMap(id -> bindings.find(registration.scope(), id))
                .filter(registration::matches).filter(value -> value.status() == CredentialBinding.Status.ACTIVE);
        boolean canChange;
        try {
            authority.requireManager(current, registration.scope());
            canChange = true;
        } catch (ApplicationException denied) {
            canChange = false;
        }
        return new HttpProviderView(route.id().toString(), Long.toString(route.revision()), registration.scope().ownerScope(), route.protocol(),
                route.code(), route.endpoint().toASCIIString(), registration.scheme(),
                binding.map(value -> value.credentialId().toString()).orElse(null),
                binding.map(value -> value.id().toString()).orElse(null),
                binding.map(value -> Long.toString(value.versionNo())).orElse(null), canChange);
    }

    private static CredentialScope scope(SecurityContext context, MetadataScope owner) {
        return switch (owner) {
            case TENANT -> new CredentialScope(context.appId(), context.tenantId());
            case APP -> CredentialScope.app(context.appId());
            case GLOBAL -> CredentialScope.global();
        };
    }
}
