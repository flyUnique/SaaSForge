package io.saasforge.sharelink.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.sharelink.domain.ResourceShareLink;
import io.saasforge.sharelink.domain.ResourceShareLinkStatus;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

public class ResourceShareLinkApplicationService {

    private static final Duration DEFAULT_TTL = Duration.ofDays(7);
    private static final Duration MAX_TTL = Duration.ofDays(30);
    private static final int MAX_PAGE_SIZE = 100;

    private final ResourceShareLinkRepository repository;
    private final ResourceShareTokenGenerator tokenGenerator;
    private final ResourceShareTokenHasher tokenHasher;
    private final LongSupplier idSupplier;
    private final Clock clock;

    public ResourceShareLinkApplicationService(
            ResourceShareLinkRepository repository,
            ResourceShareTokenGenerator tokenGenerator,
            ResourceShareTokenHasher tokenHasher,
            LongSupplier idSupplier,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.tokenGenerator = Objects.requireNonNull(tokenGenerator, "tokenGenerator");
        this.tokenHasher = Objects.requireNonNull(tokenHasher, "tokenHasher");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public CreatedResourceShareLink create(
            SecurityContext context,
            CreateResourceShareLinkCommand command
    ) {
        requireAuthenticatedUser(context);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        Instant expiresAt = command.expiresAt() == null ? now.plus(DEFAULT_TTL) : command.expiresAt();
        if (!expiresAt.isAfter(now) || expiresAt.isAfter(now.plus(MAX_TTL))) {
            throw invalid("Share link expiry is invalid");
        }
        String token = tokenGenerator.generate();
        String tokenHash = tokenHasher.hash(token);
        ResourceShareLink shareLink = new ResourceShareLink(
                idSupplier.getAsLong(),
                context.appId(),
                context.appCode(),
                context.appContext().appName(),
                context.tenantId(),
                context.tenantContext().tenantCode(),
                context.tenantContext().tenantType(),
                context.tenantContext().tenantName(),
                command.scenario(),
                command.resourceType(),
                command.resourceCode(),
                command.resourceVersionId(),
                command.resourceRevision(),
                tokenHash,
                ResourceShareLinkStatus.ACTIVE,
                expiresAt,
                context.actor().actorId(),
                null,
                now,
                now,
                null,
                0L,
                command.extensionPayload()
        );
        repository.insert(shareLink);
        return new CreatedResourceShareLink(
                shareLink.id(),
                token,
                shareLink.scenario(),
                shareLink.resourceType(),
                shareLink.resourceCode(),
                shareLink.resourceVersionId(),
                shareLink.resourceRevision(),
                shareLink.expiresAt(),
                shareLink.versionNo(),
                shareLink.extensionPayload()
        );
    }

    @Transactional(readOnly = true)
    public ResolvedResourceShareLink resolve(
            String token,
            String scenario,
            String resourceType
    ) {
        String tokenHash = tokenHasher.hash(requireToken(token));
        ResourceShareLink shareLink = repository.findByTokenHash(tokenHash)
                .filter(candidate -> candidate.scenario().equals(scenario))
                .filter(candidate -> candidate.resourceType().equals(resourceType))
                .filter(candidate -> candidate.activeAt(clock.instant()))
                .orElseThrow(ResourceShareLinkApplicationService::unavailable);
        return new ResolvedResourceShareLink(
                shareLink.id(),
                shareLink.appId(),
                shareLink.appCode(),
                shareLink.appName(),
                shareLink.tenantId(),
                shareLink.tenantCode(),
                shareLink.tenantType(),
                shareLink.tenantName(),
                shareLink.scenario(),
                shareLink.resourceType(),
                shareLink.resourceCode(),
                shareLink.resourceVersionId(),
                shareLink.resourceRevision(),
                shareLink.expiresAt(),
                shareLink.createdBy(),
                shareLink.extensionPayload()
        );
    }

    @Transactional(readOnly = true)
    public ResourceShareLinkPage pageByResource(
            SecurityContext context,
            ListResourceShareLinksQuery query
    ) {
        requireAuthenticatedUser(context);
        requireListQuery(query);
        List<ResourceShareLinkView> items = repository.pageByResource(
                        context.appId(),
                        context.tenantId(),
                        query.scenario(),
                        query.resourceType(),
                        query.resourceCode(),
                        query.limit(),
                        query.offset())
                .stream()
                .map(ResourceShareLinkApplicationService::view)
                .toList();
        long total = repository.countByResource(
                context.appId(),
                context.tenantId(),
                query.scenario(),
                query.resourceType(),
                query.resourceCode());
        return new ResourceShareLinkPage(items, total);
    }

    @Transactional(readOnly = true)
    public Optional<ResourceShareLinkView> findByResource(
            SecurityContext context,
            FindResourceShareLinkQuery query
    ) {
        requireAuthenticatedUser(context);
        requireFindQuery(query);
        return repository.findById(context.appId(), context.tenantId(), query.shareLinkId())
                .filter(candidate -> candidate.scenario().equals(query.scenario()))
                .filter(candidate -> candidate.resourceType().equals(query.resourceType()))
                .filter(candidate -> candidate.resourceCode().equals(query.resourceCode()))
                .map(ResourceShareLinkApplicationService::view);
    }

    @Transactional
    public void revoke(SecurityContext context, RevokeResourceShareLinkCommand command) {
        requireAuthenticatedUser(context);
        Objects.requireNonNull(command, "command");
        if (command.shareLinkId() == null || command.shareLinkId() <= 0
                || command.expectedVersionNo() == null || command.expectedVersionNo() < 0) {
            throw invalid("Share link revoke request is invalid");
        }
        boolean updated = repository.revoke(
                context.appId(),
                context.tenantId(),
                command.shareLinkId(),
                command.expectedVersionNo(),
                context.actor().actorId(),
                clock.instant()
        );
        if (!updated) {
            throw new ApplicationException(
                    ErrorType.CONFLICT,
                    "SHARE_LINK_VERSION_CONFLICT",
                    "Share link was changed"
            );
        }
    }

    private static void requireAuthenticatedUser(SecurityContext context) {
        if (context == null
                || context.appId() == null
                || context.appId() <= 0
                || context.tenantId() == null
                || context.tenantId() <= 0
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw invalid("Share link authenticated context is required");
        }
    }

    private static String requireToken(String token) {
        if (token == null || token.isBlank() || token.length() > 256
                || !token.matches("[A-Za-z0-9_-]+")) {
            throw unavailable();
        }
        return token;
    }

    private static void requireListQuery(ListResourceShareLinksQuery query) {
        Objects.requireNonNull(query, "query");
        requireResourceLocator(query.scenario(), query.resourceType(), query.resourceCode());
        if (query.limit() < 1 || query.limit() > MAX_PAGE_SIZE || query.offset() < 0) {
            throw invalid("Share link page request is invalid");
        }
    }

    private static void requireFindQuery(FindResourceShareLinkQuery query) {
        Objects.requireNonNull(query, "query");
        if (query.shareLinkId() == null || query.shareLinkId() <= 0) {
            throw invalid("Share link id is invalid");
        }
        requireResourceLocator(query.scenario(), query.resourceType(), query.resourceCode());
    }

    private static void requireResourceLocator(String scenario, String resourceType, String resourceCode) {
        requireUppercaseToken(scenario, "scenario");
        requireUppercaseToken(resourceType, "resourceType");
        if (resourceCode == null || resourceCode.isBlank() || resourceCode.trim().length() > 120) {
            throw invalid("Share link resource code is invalid");
        }
    }

    private static void requireUppercaseToken(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw invalid("Share link " + fieldName + " is invalid");
        }
    }

    private static ResourceShareLinkView view(ResourceShareLink shareLink) {
        return new ResourceShareLinkView(
                shareLink.id(),
                shareLink.appId(),
                shareLink.tenantId(),
                shareLink.scenario(),
                shareLink.resourceType(),
                shareLink.resourceCode(),
                shareLink.resourceVersionId(),
                shareLink.resourceRevision(),
                shareLink.status(),
                shareLink.expiresAt(),
                shareLink.createdBy(),
                shareLink.revokedBy(),
                shareLink.createdAt(),
                shareLink.updatedAt(),
                shareLink.revokedAt(),
                shareLink.versionNo(),
                shareLink.extensionPayload()
        );
    }

    private static ApplicationException invalid(String message) {
        return new ApplicationException(
                ErrorType.BAD_REQUEST,
                "SHARE_LINK_INVALID_REQUEST",
                message
        );
    }

    private static ApplicationException unavailable() {
        return new ApplicationException(
                ErrorType.NOT_FOUND,
                "SHARE_LINK_UNAVAILABLE",
                "Share link is unavailable"
        );
    }
}
