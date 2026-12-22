package io.saasforge.httpclient.core.service;

import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;

import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePage;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePageQuery;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.port.HttpProfileAuthenticationPolicyPort;
import io.saasforge.security.TraceContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

@org.springframework.transaction.annotation.Transactional
public class HttpEndpointProfileService {

    private static final Logger log = LoggerFactory.getLogger(HttpEndpointProfileService.class);

    private final HttpEndpointProfileRepository repository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final HttpProfileAuthenticationPolicyPort credentials;

    public HttpEndpointProfileService(
            HttpEndpointProfileRepository repository,
            Supplier<Long> idSupplier,
            Clock clock, HttpProfileAuthenticationPolicyPort credentials
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.credentials = Objects.requireNonNull(credentials);
    }

    public HttpEndpointProfile create(SecurityContext context, CreateHttpEndpointProfileCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long actor = maintainer(context, command.appId(), command.tenantId(), command.actorId());
        requirePrivateNetworkPermission(context, command.allowPrivateNetwork());
        if (repository.findByCode(command.appId(), command.tenantId(), command.profileCode()).isPresent()) {
            throw new HttpProfileConflictException("HTTP_PROFILE_CODE_EXISTS");
        }
        HttpEndpointProfile profile = HttpEndpointProfile.create(
                idSupplier.get(),
                command.appId(),
                command.tenantId(),
                command.profileCode(),
                command.profileName(),
                command.baseUrl(),
                command.allowedPathPatterns(),
                command.allowedMethods(),
                command.allowedHeaderNames(),
                command.allowPrivateNetwork(),
                command.authType(),
                command.authentication(),
                command.timeout(),
                clock.instant(), actor
        );
        credentials.lockCredentialOwners(context, HttpAuthenticationBinding.empty(), profile.authentication());
        credentials.validateBindings(context, profile.id(), profile.baseUrl(), profile.authType(), profile.authentication());
        repository.insert(profile);
        log.info(
                "httpProfileCreated appId={} tenantId={} profileId={} authType={} allowPrivateNetwork={} allowedMethodCount={} status={} traceId={}",
                profile.appId(),
                profile.tenantId(),
                profile.id(),
                profile.authType(),
                profile.allowPrivateNetwork(),
                profile.allowedMethods().size(),
                profile.status(),
                TraceContext.currentTraceId()
        );
        return profile;
    }

    public HttpEndpointProfile update(SecurityContext context, UpdateHttpEndpointProfileCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long actor = maintainer(context, command.appId(), command.tenantId(), command.actorId());
        HttpEndpointProfile profile = get(command.appId(), command.tenantId(), command.profileId());
        expectedVersion(profile, command.versionNo());
        credentials.lockCredentialOwners(context, profile.authentication(), command.authentication() == null
                ? HttpAuthenticationBinding.empty() : command.authentication());
        profile = locked(command.appId(), command.tenantId(), command.profileId());
        long expectedVersionNo = expectedVersion(profile, command.versionNo());
        requirePrivateNetworkPermission(context, command.allowPrivateNetwork() || profile.allowPrivateNetwork());
        credentials.validateBindings(context, profile.id(), command.baseUrl(), command.authType(), command.authentication() == null
                ? HttpAuthenticationBinding.empty() : command.authentication());
        profile.updateDetails(
                command.profileName(),
                command.baseUrl(),
                command.allowedPathPatterns(),
                command.allowedMethods(),
                command.allowedHeaderNames(),
                command.allowPrivateNetwork(),
                command.authType(),
                command.authentication(),
                command.timeout(),
                clock.instant(), actor
        );
        if (profile.versionNo() != expectedVersionNo) update(profile, expectedVersionNo);
        log.info(
                "httpProfileUpdated appId={} tenantId={} profileId={} authType={} allowPrivateNetwork={} allowedMethodCount={} status={} traceId={}",
                profile.appId(),
                profile.tenantId(),
                profile.id(),
                profile.authType(),
                profile.allowPrivateNetwork(),
                profile.allowedMethods().size(),
                profile.status(),
                TraceContext.currentTraceId()
        );
        return profile;
    }

    public HttpEndpointProfile activate(SecurityContext context, Long appId, Long tenantId, Long profileId, Long versionNo, Long actorId) {
        Long actor = maintainer(context, appId, tenantId, actorId);
        HttpEndpointProfile profile = get(appId, tenantId, profileId);
        expectedVersion(profile, versionNo);
        credentials.lockCredentialOwners(context, profile.authentication(), profile.authentication());
        profile = locked(appId, tenantId, profileId);
        long expectedVersionNo = expectedVersion(profile, versionNo);
        requirePrivateNetworkPermission(context, profile.allowPrivateNetwork());
        credentials.validateBindings(context, profile.id(), profile.baseUrl(), profile.authType(), profile.authentication());
        profile.activate(clock.instant(), actor);
        if (profile.versionNo() != expectedVersionNo) update(profile, expectedVersionNo);
        log.info(
                "httpProfileStatusChanged appId={} tenantId={} profileId={} status={} traceId={}",
                profile.appId(),
                profile.tenantId(),
                profile.id(),
                profile.status(),
                TraceContext.currentTraceId()
        );
        return profile;
    }

    public HttpEndpointProfile disable(SecurityContext context, Long appId, Long tenantId, Long profileId, Long versionNo, Long actorId) {
        Long actor = maintainer(context, appId, tenantId, actorId);
        HttpEndpointProfile profile = get(appId, tenantId, profileId);
        expectedVersion(profile, versionNo);
        credentials.lockCredentialOwners(context, profile.authentication(), profile.authentication());
        profile = locked(appId, tenantId, profileId);
        long expectedVersionNo = expectedVersion(profile, versionNo);
        profile.disable(clock.instant(), actor);
        if (profile.versionNo() != expectedVersionNo) update(profile, expectedVersionNo);
        log.info(
                "httpProfileStatusChanged appId={} tenantId={} profileId={} status={} traceId={}",
                profile.appId(),
                profile.tenantId(),
                profile.id(),
                profile.status(),
                TraceContext.currentTraceId()
        );
        return profile;
    }

    public List<HttpEndpointProfile> listActive(Long appId, Long tenantId) {
        return repository.findActive(appId, tenantId);
    }

    public HttpEndpointProfile get(Long appId, Long tenantId, Long profileId) {
        return repository.findById(appId, tenantId, profileId)
                .orElseThrow(() -> new HttpProfileNotFoundException("HTTP_PROFILE_NOT_FOUND"));
    }

    public HttpEndpointProfilePage page(HttpEndpointProfilePageQuery query) {
        return repository.page(query);
    }

    private static void requirePrivateNetworkPermission(SecurityContext context, boolean requested) {
        if (requested && !context.hasPermission("http-client:profile:private-network")) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "HTTP_PROFILE_PRIVATE_NETWORK_FORBIDDEN", "HTTP_PROFILE_PRIVATE_NETWORK_FORBIDDEN");
        }
    }

    private static Long maintainer(SecurityContext context, Long appId, Long tenantId, Long requestedActor) {
        HttpEndpointProfile.requireMaintainer(requestedActor);
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER
                || context.authMethod() != AuthenticationMethod.BEARER || context.sessionId() == null
                || !context.appId().equals(appId) || !context.tenantId().equals(tenantId)
                || !context.actor().actorId().equals(requestedActor))
            throw new ApplicationException(ErrorType.FORBIDDEN, "HTTP_PROFILE_MAINTAINER_REQUIRED", "HTTP_PROFILE_MAINTAINER_REQUIRED");
        if (!context.hasPermission("http-client:profile:write")) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "HTTP_PROFILE_PERMISSION_DENIED", "HTTP_PROFILE_PERMISSION_DENIED");
        }
        return context.actor().actorId();
    }

    private HttpEndpointProfile locked(Long appId, Long tenantId, Long id) {
        return repository.findByIdForUpdate(appId, tenantId, id)
                .orElseThrow(() -> new HttpProfileNotFoundException("HTTP_PROFILE_NOT_FOUND"));
    }

    private static long expectedVersion(HttpEndpointProfile profile, Long versionNo) {
        if (versionNo == null || versionNo < 0) throw new IllegalArgumentException("versionNo is required");
        if (profile.versionNo() != versionNo) throw new HttpProfileConflictException("HTTP_PROFILE_CONFLICT");
        return versionNo;
    }

    private void update(HttpEndpointProfile profile, long expectedVersionNo) {
        if (!repository.updateIfVersionMatches(profile, expectedVersionNo)) {
            throw new HttpProfileConflictException("HTTP_PROFILE_CONFLICT");
        }
    }
}
