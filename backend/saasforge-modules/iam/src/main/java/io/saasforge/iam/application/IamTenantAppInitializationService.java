package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.iam.core.access.IamRoleDataScopeGrant;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.initialization.CreateTenantAppInitializationTemplateCommand;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecution;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecutionStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationResult;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplate;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus;
import io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand;
import io.saasforge.iam.core.initialization.SubmitTenantAppInitializationCommand;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessInvalidationPort;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class IamTenantAppInitializationService {

    public static final String IDEMPOTENCY_KEY_PREFIX = "iam:tenant-app-init:";
    public static final String JOB_TYPE = "IAM_TENANT_APP_INITIALIZATION";
    public static final String BIZ_TYPE = "iam-tenant-app-initialization";

    private final IamTenantAppInitializationRepository repository;
    private final IamAccessRepository accessRepository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final TransactionOperations transactions;
    private final IamAccessInvalidationPort invalidation;

    public IamTenantAppInitializationService(
            IamTenantAppInitializationRepository repository,
            IamAccessRepository accessRepository,
            Supplier<Long> idSupplier,
            Clock clock,
            TransactionOperations transactions,
            IamAccessInvalidationPort invalidation
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transactions = Objects.requireNonNull(transactions);
        this.invalidation = Objects.requireNonNull(invalidation);
    }

    @org.springframework.transaction.annotation.Transactional
    public IamTenantAppInitializationTemplate createTemplate(CreateTenantAppInitializationTemplateCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        IamInitializationTargetAccess.require(command.context(), command.appId(), "write");
        repository.lockApp(command.appId());
        return repository.findTemplateByAppIdAndCode(command.appId(),command.templateCode())
                .orElseGet(() -> {
                    Instant now = clock.instant();
                    SecurityContext context = command.context();
                    IamTenantAppInitializationTemplate template = new IamTenantAppInitializationTemplate(
                            idSupplier.get(),
                            command.appId(),
                            command.templateCode(),
                            command.templateName(),
                            repository.findActiveTemplateByAppId(command.appId()).isPresent()
                                    ? IamTenantAppInitializationTemplateStatus.DISABLED : IamTenantAppInitializationTemplateStatus.ACTIVE,
                            null,
                            command.description(),
                            context.actor().actorType(),
                            context.actor().actorId(),
                            context.actor().actorType(),
                            context.actor().actorId(),
                            now,
                            now,
                            0L
                    );
                    repository.saveTemplate(template);
                    return template;
                });
    }

    public List<IamTenantAppInitializationTemplate> listTemplates(SecurityContext context, Long appId) {
        Objects.requireNonNull(appId, "appId must not be null");
        IamInitializationTargetAccess.require(context, appId, "read");
        return repository.findTemplatesByAppId(appId);
    }

    public List<IamTenantAppInitializationTemplateVersion> listTemplateVersions(SecurityContext context, Long templateId) {
        Objects.requireNonNull(templateId, "templateId must not be null");
        var template = authorizedTemplate(context, templateId, "read", false);
        return repository.findTemplateVersionsByTemplateId(template.appId(), template.templateId());
    }

    @org.springframework.transaction.annotation.Transactional
    public IamTenantAppInitializationTemplateVersion publishTemplateVersion(PublishTenantAppInitializationVersionCommand command) {
        var version=publishVersionOnly(command);
        activateTemplateVersion(command.context(),command.templateId(),version.versionId());
        return version;
    }

    @org.springframework.transaction.annotation.Transactional
    public IamTenantAppInitializationTemplateVersion publishVersionOnly(PublishTenantAppInitializationVersionCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        var located=authorizedTemplate(command.context(),command.templateId(),"write",false);
        repository.lockApp(located.appId());
        IamTenantAppInitializationTemplate template = authorizedTemplate(command.context(), command.templateId(), "write", true);
        Instant now = clock.instant();
        IamTenantAppInitializationTemplateVersion version = new IamTenantAppInitializationTemplateVersion(
                idSupplier.get(),
                template.templateId(),
                template.appId(),
                nextTemplateVersionNo(template.appId(), template.templateId()),
                IamTenantAppInitializationVersionStatus.PUBLISHED,
                command.description(),
                command.roles(),
                command.dataScopes(),
                command.rolePermissionGrants(),
                command.roleDataScopeGrants(),
                command.context().actor().actorType(),
                command.context().actor().actorId(),
                now,
                now
        );
        repository.saveTemplateVersion(version);
        var content=IamInitializationInstallationService.Content.from(template,version);
        repository.recordPublication(new IamTenantAppInitializationRepository.Publication(template.appId(),template.templateId(),version.versionId(),
                IamInitializationInstallationService.encode(content),IamInitializationInstallationService.digest(content),
                command.context().actor().actorType(),command.context().actor().actorId(),now));
        return repository.findExactVersion(template.appId(),template.templateId(),version.versionId())
                .orElseThrow(()->new IllegalStateException("IAM publication row missing"));
    }

    private long nextTemplateVersionNo(Long appId, Long templateId) {
        return repository.pageExactVersions(appId, templateId, 0, 1).stream()
                .mapToLong(IamTenantAppInitializationTemplateVersion::versionNo)
                .max()
                .orElse(0L) + 1;
    }

    @org.springframework.transaction.annotation.Transactional
    public IamTenantAppInitializationTemplateVersion activateTemplateVersion(
            SecurityContext context,
            Long templateId,
            Long versionId
    ) {
        Objects.requireNonNull(context, "context must not be null");
        var located=authorizedTemplate(context,templateId,"write",false);
        repository.lockApp(located.appId());
        IamTenantAppInitializationTemplate template = authorizedTemplate(context, templateId, "write", true);
        IamTenantAppInitializationTemplateVersion version = findTemplateVersionOrThrow(template, versionId);
        if (version.status() != IamTenantAppInitializationVersionStatus.PUBLISHED) {
            throw IamTenantAppInitializationException.templateVersionNotPublished(versionId);
        }
        if (template.status()==IamTenantAppInitializationTemplateStatus.ACTIVE && Objects.equals(template.activeVersionId(), version.versionId())) {
            return version;
        }
        for (var active:repository.findTemplatesByAppId(template.appId())) {
            if (active.status()!=IamTenantAppInitializationTemplateStatus.ACTIVE || active.templateId().equals(template.templateId())) continue;
            repository.saveTemplate(new IamTenantAppInitializationTemplate(active.templateId(),active.appId(),active.templateCode(),active.templateName(),
                    IamTenantAppInitializationTemplateStatus.DISABLED,active.activeVersionId(),active.description(),active.createdByType(),active.createdById(),
                    context.actor().actorType(),context.actor().actorId(),active.createdAt(),clock.instant(),active.versionNo()+1));
        }
        repository.activateTemplateVersion(
                template.templateId(),
                version.versionId(),
                context.actor().actorType(),
                context.actor().actorId(),
                clock.instant()
        );
        return version;
    }

    @org.springframework.transaction.annotation.Transactional
    public void deleteTemplateVersion(SecurityContext context, Long templateId, Long versionId) {
        Objects.requireNonNull(context, "context must not be null");
        IamTenantAppInitializationTemplate template = authorizedTemplate(context, templateId, "write", true);
        IamTenantAppInitializationTemplateVersion version = findTemplateVersionOrThrow(template, versionId);
        if (Objects.equals(template.activeVersionId(), version.versionId())) {
            throw IamTenantAppInitializationException.activeTemplateVersionDeleteForbidden(versionId);
        }
        if (repository.existsExecutionByTemplateVersionId(version.versionId())) {
            throw IamTenantAppInitializationException.templateVersionInUse(version.versionId());
        }
        if (version.publishedAt() != null) {
            throw IamTenantAppInitializationException.publishedTemplateVersionDeleteForbidden(versionId);
        }
        repository.deleteTemplateVersion(template.templateId(), version.versionId());
    }

    private IamTenantAppInitializationTemplate authorizedTemplate(SecurityContext context, Long templateId, String action, boolean lock) {
        var discovered = findTemplateOrThrow(templateId);
        IamInitializationTargetAccess.require(context, discovered.appId(), action);
        return (lock ? repository.lockExactTemplate(discovered.appId(), templateId)
                : repository.findExactTemplate(discovered.appId(), templateId))
                .orElseThrow(() -> IamTenantAppInitializationException.templateNotFound(templateId));
    }

    private IamTenantAppInitializationTemplate findTemplateOrThrow(Long templateId) {
        Objects.requireNonNull(templateId, "templateId must not be null");
        return repository.findTemplateById(templateId)
                .orElseThrow(() -> IamTenantAppInitializationException.templateNotFound(templateId));
    }

    private IamTenantAppInitializationTemplateVersion findTemplateVersionOrThrow(
            IamTenantAppInitializationTemplate template,
            Long versionId
    ) {
        Objects.requireNonNull(versionId, "versionId must not be null");
        IamTenantAppInitializationTemplateVersion version = repository.findExactVersion(template.appId(), template.templateId(), versionId)
                .orElseThrow(() -> IamTenantAppInitializationException.templateVersionNotFound(
                        template.templateId(),
                        versionId
                ));
        if (!Objects.equals(version.templateId(), template.templateId())
                || !Objects.equals(version.appId(), template.appId())) {
            throw IamTenantAppInitializationException.templateVersionNotFound(template.templateId(), versionId);
        }
        return version;
    }

    public IamTenantAppInitializationExecution submitTenantAppInitialization(
            SubmitTenantAppInitializationCommand command
    ) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.context().isCurrentTenant(command.tenantId())
                && Objects.equals(command.context().appId(), command.appId())) {
            throw IamTenantAppInitializationException.currentTenantAppNotAllowed(
                    command.tenantId(),
                    command.appId()
            );
        }
        IamTenantAppInitializationTemplateVersion version = repository.findActiveVersionByAppId(command.appId())
                .orElseThrow(() -> IamTenantAppInitializationException.activeTemplateNotFound(command.appId()));
        String idempotencyKey = idempotencyKey(command.tenantId(), command.appId(), version.versionId());
        return repository.findExecutionByIdempotencyKey(command.tenantId(), idempotencyKey)
                .orElseGet(() -> {
                    Instant now = clock.instant();
                    IamTenantAppInitializationExecution execution = new IamTenantAppInitializationExecution(
                            idSupplier.get(),
                            command.tenantId(),
                            command.appId(),
                            version.templateId(),
                            version.versionId(),
                            IamTenantAppInitializationExecutionStatus.PENDING,
                            command.triggerMode(),
                            null,
                            idempotencyKey,
                            Map.of(),
                            null,
                            command.context().actor().actorType(),
                            command.context().actor().actorId(),
                            null,
                            null,
                            now,
                            now,
                            0L
                    );
                    repository.saveExecution(execution);
                    return execution;
                });
    }

    public IamTenantAppInitializationExecution markAsyncJobSubmitted(Long executionId, Long asyncJobId) {
        Objects.requireNonNull(executionId, "executionId must not be null");
        Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        IamTenantAppInitializationExecution execution = repository.findExecutionById(executionId)
                .orElseThrow(() -> IamTenantAppInitializationException.executionNotFound(executionId));
        if (asyncJobId.equals(execution.asyncJobId())) {
            return execution;
        }
        IamTenantAppInitializationExecution updated = execution.withAsyncJobId(asyncJobId, clock.instant());
        repository.saveExecution(updated);
        return updated;
    }

    public IamTenantAppInitializationExecution findExecution(Long executionId) {
        Objects.requireNonNull(executionId, "executionId must not be null");
        return repository.findExecutionById(executionId)
                .orElseThrow(() -> IamTenantAppInitializationException.executionNotFound(executionId));
    }

    // Preserve failure status independently from the transaction that applies all grants and records success.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IamTenantAppInitializationResult runInitialization(Long executionId) {
        IamTenantAppInitializationExecution execution = repository.findExecutionById(executionId)
                .orElseThrow(() -> IamTenantAppInitializationException.executionNotFound(executionId));
        Instant startedAt = clock.instant();
        IamTenantAppInitializationExecution running = execution.running(startedAt);
        repository.saveExecution(running);
        try {
            return transactions.execute(status -> applyInitialization(running));
        } catch (RuntimeException exception) {
            IamTenantAppInitializationExecution failed = running.failed(exception.getMessage(), clock.instant());
            repository.saveExecution(failed);
            throw exception;
        }
    }

    public static String idempotencyKey(Long tenantId, Long appId, Long versionId) {
        return IDEMPOTENCY_KEY_PREFIX + tenantId + ":" + appId + ":" + versionId;
    }

    private IamTenantAppInitializationResult applyInitialization(IamTenantAppInitializationExecution running) {
        var version = repository.findTemplateVersionById(running.appId(), running.templateVersionId())
                .filter(row -> row.appId().equals(running.appId()) && row.templateId().equals(running.templateId())
                        && row.versionId().equals(running.templateVersionId()))
                .orElseThrow(() -> IamTenantAppInitializationException.templateNotFound(running.templateId()));
        if (version.status() != IamTenantAppInitializationVersionStatus.PUBLISHED) {
            throw IamTenantAppInitializationException.templateVersionNotPublished(version.versionId());
        }

        List<IamRole> newRoles = new ArrayList<>();
        Map<String, IamRole> roles = planRoles(running, version, newRoles);
        List<IamDataScope> newScopes = new ArrayList<>();
        Map<String, IamDataScope> scopes = planScopes(running.tenantId(), version, newScopes);
        var scopeChanges = planScopeGrants(running, version, roles, scopes);
        var permissionChanges = planPermissionGrants(running, version, roles);

        newRoles.forEach(accessRepository::saveRole);
        newScopes.forEach(accessRepository::saveDataScope);
        var inserted = permissionChanges.isEmpty() ? List.<IamRolePermissionGrant>of()
                : accessRepository.addRolePermissions(permissionChanges);
        var source = IamScopeChangeSource.initialization(running, clock.instant());
        scopeChanges.forEach((roleId, grants) -> accessRepository.changeRoleDataScopes(
                running.tenantId(), roleId, List.of(), grants, source));
        Set<Long> affected = new LinkedHashSet<>(scopeChanges.keySet());
        inserted.forEach(grant -> affected.add(grant.roleId()));
        affected.forEach(roleId -> invalidation.invalidateRole(running.tenantId(), roleId));

        Map<String, Object> summary = Map.of("roleCount", roles.size(), "dataScopeCount", scopes.size(),
                "rolePermissionGrantCount", inserted.size(),
                "roleDataScopeGrantCount", scopeChanges.values().stream().mapToInt(List::size).sum());
        repository.saveExecution(running.succeeded(summary, clock.instant()));
        return new IamTenantAppInitializationResult(running.executionId(),
                IamTenantAppInitializationExecutionStatus.SUCCEEDED, summary);
    }

    private Map<String, IamRole> planRoles(IamTenantAppInitializationExecution execution,
            IamTenantAppInitializationTemplateVersion version, List<IamRole> newRoles) {
        Long tenantId = execution.tenantId();
        Map<String, IamRole> roles = new LinkedHashMap<>();
        // Use the same lock as manual grants. Stable ordering avoids deadlocks across overlapping templates.
        version.roles().stream().map(IamTenantAppInitializationRoleDefinition::roleCode).distinct()
                .map(code -> accessRepository.findRoleByCode(tenantId, code))
                .flatMap(java.util.Optional::stream).sorted(Comparator.comparing(IamRole::roleId))
                .forEach(found -> {
                    IamRole locked = accessRepository.lockRoleById(tenantId, found.roleId())
                            .filter(row -> tenantId.equals(row.tenantId()) && found.roleCode().equals(row.roleCode()))
                            .orElseThrow(() -> IamTenantAppInitializationException.roleNotFound(found.roleCode()));
                    roles.put(locked.roleCode(), locked);
                });
        for (var definition : version.roles()) {
            var expected = IamUserType.valueOf(definition.userType());
            var role = roles.computeIfAbsent(definition.roleCode(), code -> {
                Instant now = clock.instant();
                var created = new IamRole(tenantId, idSupplier.get(), code, definition.roleName(), expected,
                        IamRoleStatus.ACTIVE, definition.description(), now, now);
                newRoles.add(created);
                return created;
            });
            if (role.userType() != expected) {
                throw IamTenantAppInitializationException.roleConflict(version.versionId(), role.roleCode(),
                        "expected " + expected + ", found " + role.userType());
            }
        }
        return roles;
    }

    private Map<String, IamDataScope> planScopes(Long tenantId, IamTenantAppInitializationTemplateVersion version,
            List<IamDataScope> newScopes) {
        Map<String, IamDataScope> scopes = new LinkedHashMap<>();
        for (var definition : version.dataScopes()) {
            scopes.computeIfAbsent(dataScopeKey(definition), ignored -> accessRepository.findDataScope(
                    tenantId, definition.resourceCode(), definition.scopeType(), definition.bindingType(),
                    definition.bindingId()).orElseGet(() -> {
                        var scope = new IamDataScope(idSupplier.get(), tenantId, definition.resourceCode(),
                                definition.scopeType(), definition.bindingType(), definition.bindingId(),
                                definition.description());
                        newScopes.add(scope);
                        return scope;
                    }));
        }
        return scopes;
    }

    private Map<Long, List<IamRoleDataScopeGrant>> planScopeGrants(IamTenantAppInitializationExecution execution,
            IamTenantAppInitializationTemplateVersion version, Map<String, IamRole> roles,
            Map<String, IamDataScope> scopes) {
        Long tenantId = execution.tenantId();
        Map<Long, List<IamRoleDataScopeGrant>> additions = new LinkedHashMap<>();
        if (version.roleDataScopeGrants().isEmpty()) return additions;
        var catalog = accessRepository.findDataScopes(tenantId).stream()
                .collect(Collectors.toMap(IamDataScope::dataScopeId, scope -> scope));
        var byRole = version.roleDataScopeGrants().stream().collect(Collectors.groupingBy(
                IamTenantAppInitializationRoleDataScopeGrantDefinition::roleCode, LinkedHashMap::new, Collectors.toList()));
        byRole.forEach((code, definitions) -> {
            var role = requireRole(roles, code);
            Map<Long, IamDataScope> combined = new LinkedHashMap<>();
            for (Long id : accessRepository.findRoleDataScopeIds(tenantId, role.roleId())) {
                var scope = catalog.get(id);
                if (scope == null) throw IamTenantAppInitializationException.dataScopeNotFound(id.toString());
                combined.put(id, scope);
            }
            for (var definition : definitions) {
                var scope = scopes.get(dataScopeKey(definition));
                if (scope == null) throw IamTenantAppInitializationException.dataScopeNotFound(definition.resourceCode());
                if (combined.putIfAbsent(scope.dataScopeId(), scope) == null) {
                    additions.computeIfAbsent(role.roleId(), ignored -> new ArrayList<>()).add(
                            new IamRoleDataScopeGrant(tenantId, idSupplier.get(), role.roleId(),
                                    scope.dataScopeId(), clock.instant()));
                }
            }
            IamRoleDataScopes.conflictingResource(combined.values()).ifPresent(resource -> {
                throw IamTenantAppInitializationException.roleConflict(version.versionId(), code,
                        "multiple scopes for resource " + resource);
            });
        });
        return additions;
    }

    private List<IamRolePermissionGrant> planPermissionGrants(IamTenantAppInitializationExecution execution,
            IamTenantAppInitializationTemplateVersion version, Map<String, IamRole> roles) {
        Long tenantId = execution.tenantId();
        Map<Long, Set<Long>> existing = new LinkedHashMap<>();
        List<IamRolePermissionGrant> changes = new ArrayList<>();
        for (var definition : version.rolePermissionGrants()) {
            IamRole role = requireRole(roles, definition.roleCode());
            IamPermission permission = accessRepository.findPermissionByCode(
                    tenantId, execution.appId(), definition.permissionCode()).orElseThrow(
                            () -> IamTenantAppInitializationException.permissionNotFound(definition.permissionCode()));
            if (existing.computeIfAbsent(role.roleId(), id ->
                    new LinkedHashSet<>(accessRepository.findRolePermissionIds(tenantId, id))).add(permission.permissionId())) {
                changes.add(new IamRolePermissionGrant(tenantId, idSupplier.get(), role.roleId(),
                        permission.permissionId(), clock.instant()));
            }
        }
        return changes;
    }

    private static IamRole requireRole(Map<String, IamRole> roles, String roleCode) {
        IamRole role = roles.get(roleCode);
        if (role == null) {
            throw IamTenantAppInitializationException.roleNotFound(roleCode);
        }
        return role;
    }

    private static String dataScopeKey(IamTenantAppInitializationDataScopeDefinition definition) {
        return definition.resourceCode() + ":" + definition.scopeType() + ":"
                + definition.bindingType() + ":" + definition.bindingId();
    }

    private static String dataScopeKey(IamTenantAppInitializationRoleDataScopeGrantDefinition definition) {
        return definition.resourceCode() + ":" + definition.scopeType() + ":"
                + definition.bindingType() + ":" + definition.bindingId();
    }
}
