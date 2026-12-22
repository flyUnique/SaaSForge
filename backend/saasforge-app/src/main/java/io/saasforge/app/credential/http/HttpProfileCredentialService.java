package io.saasforge.app.credential.http;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialSecurity;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.service.CreateHttpEndpointProfileCommand;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.httpclient.core.service.HttpProfileConflictException;
import io.saasforge.httpclient.core.service.UpdateHttpEndpointProfileCommand;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** Cross-capability composition. Both resource creation and real credential bindings commit together. */
@Transactional
public class HttpProfileCredentialService {
    public static final String CONSUMER_TYPE = "HTTP_ENDPOINT_PROFILE";
    public static final String AUTH_PURPOSE = "HTTP_AUTH";
    public static final String TLS_PURPOSE = "HTTP_TLS";
    private final HttpEndpointProfileService profiles;
    private final HttpEndpointProfileRepository profileRepository;
    private final CredentialRepository credentials;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;

    public HttpProfileCredentialService(HttpEndpointProfileService profiles, HttpEndpointProfileRepository profileRepository,
            CredentialRepository credentials, CredentialBindingRepository bindings, CredentialBindingService bindingService) {
        this.profiles = Objects.requireNonNull(profiles);
        this.profileRepository = Objects.requireNonNull(profileRepository);
        this.credentials = Objects.requireNonNull(credentials);
        this.bindings = Objects.requireNonNull(bindings);
        this.bindingService = Objects.requireNonNull(bindingService);
    }

    public HttpEndpointProfile create(SecurityContext context, SaveHttpProfileCommand command) {
        var scope = scope(context);
        CredentialSecurity.maintainer(context, scope, "http-client:profile:write");
        requireSelectedUse(context, command.selection(), true);
        lockOwners(scope, null, command.selection());
        // NONE is visible only inside this transaction. A consumer must exist before it can be authorized for binding.
        var profile = profiles.create(context, new CreateHttpEndpointProfileCommand(scope.appId(), scope.tenantId(),
                command.profileCode(), command.profileName(), command.baseUrl(), command.allowedPathPatterns(), command.allowedMethods(),
                command.allowedHeaderNames(), command.allowPrivateNetwork(), HttpAuthType.NONE, null, command.timeout(), context.actor().actorId()));
        var authentication = configure(context, profile, command);
        if (authentication.equals(HttpAuthenticationBinding.empty())) return profile;
        return profiles.update(context, update(context, profile, command, authentication));
    }

    public HttpEndpointProfile update(SecurityContext context, Long id, SaveHttpProfileCommand command) {
        var scope = scope(context);
        CredentialSecurity.maintainer(context, scope, "http-client:profile:write");
        requireSelectedUse(context, command.selection(), false);
        var snapshot = profiles.get(scope.appId(), scope.tenantId(), id);
        requireVersion(snapshot, command.versionNo());
        lockOwners(scope, snapshot, command.selection());
        var current = profileRepository.findByIdForUpdate(scope.appId(), scope.tenantId(), id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "HTTP_PROFILE_NOT_FOUND"));
        requireVersion(current, command.versionNo());
        var auth = find(scope, current.authentication().credentialBindingId());
        var tls = find(scope, current.authentication().tlsBindingId());
        var selection = command.selection();
        boolean changeAuth = !matches(scope, auth, selection.credentialId(), command,
                command.authType() == HttpAuthType.NONE ? null : CredentialAuthenticationScheme.valueOf(command.authType().name()),
                selection.oauthConnectionId(), selection.scopes(), selection.audience());
        boolean changeTls = !matches(scope, tls, selection.tlsCredentialId(), command,
                CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE, null, Set.of(), null);
        if (changeAuth || changeTls) {
            if (changeAuth && auth != null && auth.status() == CredentialBinding.Status.ACTIVE) {
                bindingService.unbind(context, scope, auth.id(), auth.versionNo());
            }
            if (changeTls && tls != null && tls.status() == CredentialBinding.Status.ACTIVE) {
                bindingService.unbind(context, scope, tls.id(), tls.versionNo());
            }
            var staged = new HttpAuthenticationBinding(changeAuth ? null : current.authentication().credentialBindingId(),
                    changeTls ? null : current.authentication().tlsBindingId(), changeAuth
                    ? io.saasforge.httpclient.core.model.HttpAuthOptions.empty() : command.authOptions());
            current = profiles.update(context, new UpdateHttpEndpointProfileCommand(scope.appId(), scope.tenantId(), id,
                    command.profileName(), command.baseUrl(), command.allowedPathPatterns(), command.allowedMethods(),
                    command.allowedHeaderNames(), command.allowPrivateNetwork(), changeAuth ? HttpAuthType.NONE : command.authType(),
                    staged, command.timeout(), current.versionNo(), context.actor().actorId()));
        }
        var authentication = configure(context, current, command);
        return profiles.update(context, update(context, current, command, authentication));
    }

    public HttpCredentialSelection selection(HttpEndpointProfile profile) {
        var scope = new CredentialScope(profile.appId(), profile.tenantId());
        var auth = find(scope, profile.authentication().credentialBindingId());
        var tls = find(scope, profile.authentication().tlsBindingId());
        return new HttpCredentialSelection(auth == null ? null : auth.credentialId(), tls == null ? null : tls.credentialId(),
                auth == null ? null : auth.oauthConnectionId(), auth == null ? Set.of() : auth.allowedScopes(), auth == null ? null : auth.audience());
    }

    private HttpAuthenticationBinding configure(SecurityContext context, HttpEndpointProfile profile, SaveHttpProfileCommand command) {
        var selection = command.selection();
        Long authId = rebind(context, profile, command, profile.authentication().credentialBindingId(), selection.credentialId(),
                AUTH_PURPOSE, command.authType() == HttpAuthType.NONE ? null : CredentialAuthenticationScheme.valueOf(command.authType().name()),
                selection.oauthConnectionId(), selection.scopes(), selection.audience());
        Long tlsId = rebind(context, profile, command, profile.authentication().tlsBindingId(), selection.tlsCredentialId(),
                TLS_PURPOSE, CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE, null, Set.of(), null);
        return new HttpAuthenticationBinding(authId, tlsId, command.authOptions());
    }

    private Long rebind(SecurityContext context, HttpEndpointProfile profile, SaveHttpProfileCommand command, Long oldId,
            Long credentialId, String purpose, CredentialAuthenticationScheme scheme, Long connectionId, Set<String> scopes, String audience) {
        var scope = scope(context);
        var old = find(scope, oldId);
        if (matches(scope, old, credentialId, command, scheme, connectionId, scopes, audience)) return old == null ? null : old.id();
        if (old != null && old.status() == CredentialBinding.Status.ACTIVE) {
            bindingService.unbind(context, scope, old.id(), old.versionNo());
        }
        if (credentialId == null) return null;
        return bindingService.bind(context, new BindCredentialCommand(scope, credentialId,
                new CredentialConsumerRef(CONSUMER_TYPE, profile.id()), purpose, command.baseUrl(), scheme, connectionId, scopes, audience)).id();
    }

    private boolean matches(CredentialScope scope, CredentialBinding old, Long credentialId, SaveHttpProfileCommand command,
            CredentialAuthenticationScheme scheme, Long connectionId, Set<String> scopes, String audience) {
        if (old == null && credentialId == null) return true;
        if (credentialId == null || old == null) return false;
        var root = credentials.find(scope, credentialId)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
        return old.status() == CredentialBinding.Status.ACTIVE
                && old.credentialId().equals(credentialId) && old.scheme() == scheme
                && old.policyGeneration() == root.policyGeneration()
                && old.targetOrigin().equals(HttpsOrigins.canonical(command.baseUrl()))
                && Objects.equals(old.oauthConnectionId(), connectionId) && old.allowedScopes().equals(scopes)
                && Objects.equals(old.audience(), audience);
    }

    private void lockOwners(CredentialScope scope, HttpEndpointProfile old, HttpCredentialSelection selection) {
        var owners = new TreeSet<Long>();
        if (selection.credentialId() != null) owners.add(selection.credentialId());
        if (selection.tlsCredentialId() != null) owners.add(selection.tlsCredentialId());
        if (old != null) {
            var auth = find(scope, old.authentication().credentialBindingId());
            var tls = find(scope, old.authentication().tlsBindingId());
            if (auth != null) owners.add(auth.credentialId());
            if (tls != null) owners.add(tls.credentialId());
        }
        for (Long id : owners) credentials.findForUpdate(scope, id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
    }

    private CredentialBinding find(CredentialScope scope, Long id) {
        return id == null ? null : bindings.find(scope, id)
                .orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
    }

    private static UpdateHttpEndpointProfileCommand update(SecurityContext context, HttpEndpointProfile profile,
            SaveHttpProfileCommand command, HttpAuthenticationBinding authentication) {
        return new UpdateHttpEndpointProfileCommand(context.appId(), context.tenantId(), profile.id(), command.profileName(),
                command.baseUrl(), command.allowedPathPatterns(), command.allowedMethods(), command.allowedHeaderNames(), command.allowPrivateNetwork(),
                command.authType(), authentication, command.timeout(), profile.versionNo(), context.actor().actorId());
    }

    private static CredentialScope scope(SecurityContext context) { return new CredentialScope(context.appId(), context.tenantId()); }
    private static void requireSelectedUse(SecurityContext context, HttpCredentialSelection selection, boolean creation) {
        if (selection.credentialId() == null && selection.tlsCredentialId() == null) return;
        CredentialSecurity.maintainer(context, scope(context), "credential:material:use");
        if (creation) CredentialSecurity.maintainer(context, scope(context), "credential:binding:write");
    }
    private static void requireVersion(HttpEndpointProfile profile, Long version) {
        if (version == null || version < 0) throw new IllegalArgumentException("HTTP_PROFILE_VERSION_REQUIRED");
        if (profile.versionNo() != version) throw new HttpProfileConflictException("HTTP_PROFILE_CONFLICT");
    }
}
