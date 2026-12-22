package io.saasforge.app.credential.jdbc;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.dataexchange.adapter.datasource.jdbc.ExchangeDataSourceConfigurationException;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionException;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourceAccessDeniedException;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;

import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.TYPE;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.consumer;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.owner;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.policy;
import static io.saasforge.app.credential.jdbc.JdbcExecutionAuthority.denied;
import static io.saasforge.app.credential.jdbc.JdbcExecutionAuthority.nativeOwner;

final class ManagedJdbcCredentials implements JdbcManagedCredentialPort, ScopedCredentialConsumerPort {
    private final JdbcCredentialSlots slots;
    private final DataSourceConfigurationRevisionRepository revisions;
    private final ExchangeDataSourceRepository sources;
    private final JdbcConnectionPropertiesResolver resolver;
    private final CurrentCredentialUser users;
    private final JdbcExecutionAuthority executions;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final ObjectProvider<CredentialBindingService> bindingService;
    private final ObjectProvider<CredentialAccessService> access;
    private final Clock clock;
    private final ObjectProvider<JdbcDataSourceConnectionFactory> pools;

    ManagedJdbcCredentials(JdbcCredentialSlots slots, DataSourceConfigurationRevisionRepository revisions,
            ExchangeDataSourceRepository sources, JdbcConnectionPropertiesResolver resolver, CurrentCredentialUser users,
            JdbcExecutionAuthority executions, CredentialRepository records, CredentialBindingRepository bindings,
            ObjectProvider<CredentialBindingService> bindingService, ObjectProvider<CredentialAccessService> access, Clock clock,
            ObjectProvider<JdbcDataSourceConnectionFactory> pools) {
        this.slots = slots;
        this.revisions = revisions;
        this.sources = sources;
        this.resolver = resolver;
        this.users = users;
        this.executions = executions;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.access = access;
        this.clock = clock;
        this.pools = pools;
    }

    private record Source(DataSourceConfigurationRevision revision, ExchangeDataSource dataSource,
            ExchangeDataSourceVersion version, Target target) { }
    private record Selection(Source selected, Source credential, JdbcCredentialSlots.Link link, List<Source> templates) { }
    private record Proof(JdbcCredentialExecution execution, Long selectedRevisionId, Target target, Long bindingId,
            String reference) implements CredentialExecution.AppProof { }

    @Override
    public String consumerType() { return TYPE; }

    @Override
    public Optional<DataSourceConfigurationRevision> findDefault(MetadataOwner owner, ExchangeDataSourceVersion version) {
        return slots.findDefault(owner, version).flatMap(id -> revisions.find(owner.appId(), id))
                .filter(revision -> revision.owner().equals(owner) && revision.dataSourceId().equals(version.dataSourceId())
                        && revision.dataSourceVersionId().equals(version.versionId())
                        && revision.dataSourceVersionDigest().equals(version.contentDigest()));
    }

    @Override
    public boolean isConfigured(MetadataOwner owner, ExchangeDataSourceVersion version) {
        var revision = findDefault(owner, version).orElse(null);
        if (revision == null) {
            return false;
        }
        try {
            var target = resolver.managedTarget(version,
                    new SecretContext(version.dataSourceId(), version.versionId(), owner), revision);
            var selection = select(revision.appId(), revision.id(), target, false);
            if (owner.scope() == MetadataScope.TENANT) {
                for (var template : selection.templates()) {
                    requireTemplateGrant(template, owner.tenantId(), false);
                }
            }
            var binding = binding(selection);
            return records.version(binding.scope(), binding.credentialId(), binding.fixedMaterialVersion()).isPresent();
        } catch (ExchangeDataSourceAccessDeniedException | DataSourceConfigurationRevisionException
                 | ExchangeDataSourceConfigurationException unavailable) {
            return false;
        }
    }

    @Override
    public void bind(SecurityContext original, DataSourceConfigurationRevision revision, Target target, Long credentialId) {
        var current = requireMaintainer(original, revision);
        var scope = owner(revision);
        var root = records.find(scope, credentialId).orElseThrow(JdbcExecutionAuthority::denied);
        var binding = bindingService.getObject().bindScoped(current, new BindCredentialCommand(scope, credentialId, scope,
                consumer(revision), PURPOSE, policy(revision, target), SCHEME, root.currentVersion()));
        slots.insert(revision, binding.id(), revision.id(), null, true);
    }

    @Override
    public void inherit(SecurityContext original, DataSourceConfigurationRevision revision, Target target,
            DataSourceConfigurationRevision template, Long consumingTenantId) {
        if (!original.appId().equals(revision.appId()) || !original.appId().equals(template.appId())
                || template.metadataScope() == MetadataScope.TENANT && !template.owner().equals(revision.owner())) throw denied();
        var selected = select(template.appId(), template.id(), target, true);
        if (!selected.selected().revision().equals(template) || !selected.selected().dataSource().enabled()
                || !selected.selected().version().isExecutableWhenPinned()) throw denied();
        lock(template, target, consumingTenantId);
        var binding = binding(selected);
        slots.insert(revision, binding.id(), selected.credential().revision().id(), template.id(), true);
    }

    @Override
    public void verify(DataSourceConfigurationRevision revision, Target target) {
        var selection = select(revision.appId(), revision.id(), target, false);
        binding(selection);
    }

    @Override
    public void lock(DataSourceConfigurationRevision revision, Target target, Long consumingTenantId) {
        var selection = select(revision.appId(), revision.id(), target, true);
        if (consumingTenantId != null) {
            requireTemplateGrant(selection.selected(), consumingTenantId, true);
            for (var template : selection.templates()) requireTemplateGrant(template, consumingTenantId, true);
        }
        var binding = binding(selection);
        records.findForUpdate(binding.scope(), binding.credentialId()).orElseThrow(JdbcExecutionAuthority::denied);
        if (bindings.findForUpdate(binding.scope(), binding.id()).filter(binding::equals).isEmpty()) throw denied();
        binding(selection);
    }

    @Override
    public AuthorizedConnection authorize(JdbcCredentialExecution execution, DataSourceConfigurationRevision revision, Target target) {
        var selected = select(revision.appId(), revision.id(), target, false);
        var binding = binding(selected);
        var origin = executions.verify(execution, selected.selected().revision(), false);
        var proof = new Proof(execution, revision.id(), target, binding.id(), origin.reference());
        var context = new CredentialUseContext(binding.scope(), binding.consumerScope(), binding.consumer(), PURPOSE,
                binding.consumerPolicy(), origin.deadline(),
                new CredentialExecution.App(origin.auditContext(), origin.reference(), proof), binding.bindingGeneration());
        var generation = new Generation(binding.id(), binding.bindingGeneration(), binding.fixedMaterialVersion(),
                binding.policyGeneration());
        return new AuthorizedConnection() {
            @Override public Generation generation() { return generation; }

            @Override public void admit() {
                access.getObject().withMaterial(context, binding.id(), (material, permit) -> {
                    permit.consume();
                    return null;
                });
            }

            @Override public <T> T connect(MaterialUse<T> use) {
                return access.getObject().withMaterial(context, binding.id(), (material, permit) -> {
                    if (!(material instanceof CredentialMaterial.UsernamePassword password)) throw denied();
                    char[] characters = password.password().toCharArray();
                    try {
                        permit.consume();
                        return use.use(password.username(), characters);
                    } finally {
                        Arrays.fill(characters, '\0');
                    }
                });
            }
        };
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        var source = source(command.consumerScope().appId(), command.consumerPolicy().revision());
        var revision = source.revision();
        requireMaintainer(context, revision);
        lockRevision(source);
        if (source.version().status() != ExchangeVersionStatus.DRAFT || !TYPE.equals(command.consumer().type())
                || !consumer(revision).equals(command.consumer()) || !owner(revision).equals(command.consumerScope())
                || !PURPOSE.equals(command.purpose()) || command.scheme() != SCHEME
                || command.fixedMaterialVersion() == null || slots.find(revision).isPresent()) throw denied();
        return policy(revision, source.target());
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        var revision = revisions.find(binding.consumerScope().appId(), binding.consumerPolicy().revision())
                .orElseThrow(JdbcExecutionAuthority::denied);
        requireMaintainer(context, revision);
        if (!owner(revision).equals(binding.consumerScope()) || !consumer(revision).equals(binding.consumer())
                || !slots.find(revision).filter(link -> link.bindingId().equals(binding.id())).isPresent()) throw denied();
        // A superseded draft digest no longer matches lockOwned; lock the live parent before retiring its old slot.
        slots.lockSource(revision);
        if (slots.stillReferenced(revision.appId(), binding.id())) throw denied();
    }

    @Override
    public void bindingInvalidated(CredentialBinding binding) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                pools.ifAvailable(factory -> factory.evictBinding(binding.consumerScope().appId(), binding.id(),
                        binding.bindingGeneration()));
            }
        });
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !proof.bindingId().equals(binding.id())
                || !proof.reference().equals(execution.reference()) || !binding.scope().equals(binding.consumerScope())) throw denied();
        var selected = select(execution.sourceAppId(), proof.selectedRevisionId(), proof.target(), false);
        var admission = executions.verify(proof.execution(), selected.selected().revision(), true);
        if (!admission.reference().equals(execution.reference())
                || !admission.auditContext().tenantId().equals(execution.tenantId())
                || !admission.auditContext().actor().equals(execution.securityContext().actor())) throw denied();
        selected = select(execution.sourceAppId(), proof.selectedRevisionId(), proof.target(), true);
        var revision = selected.credential().revision();
        if (!owner(revision).equals(binding.consumerScope()) || !consumer(revision).equals(binding.consumer())
                || !selected.link().bindingId().equals(binding.id())) throw denied();

        var operation = proof.execution().operation();
        var source = selected.selected();
        Long tenant = proof.execution().consumingTenantId();
        if (operation == JdbcCredentialExecution.Operation.PROBE) {
            if (!source.version().pinnedExecutionAllowed()) throw denied();
        } else if (operation == JdbcCredentialExecution.Operation.PREPARATION) {
            if (source.version().status() != ExchangeVersionStatus.SEALED && !source.version().isExecutableWhenPinned()) throw denied();
        } else {
            if (!source.dataSource().enabled() || !source.version().isExecutableWhenPinned()) throw denied();
            requireTemplateGrant(source, tenant, true);
        }
        for (var template : selected.templates()) requireTemplateGrant(template, tenant, true);
        if (executions.requiresDefault(proof.execution()) && findDefault(source.revision().owner(), source.version())
                .filter(defaultRevision -> defaultRevision.id().equals(source.revision().id())).isEmpty()) throw denied();
        if (admission.exportStamp() != null) {
            executions.requireLockedExportStamp(admission.exportStamp(), source.revision().id());
        }
        return new AppAdmission(policy(revision, selected.credential().target()), admission.deadline());
    }

    private void requireTemplateGrant(Source source, Long tenantId, boolean lock) {
        var revision = source.revision();
        if (revision.metadataScope() == MetadataScope.TENANT) {
            if (!revision.tenantId().equals(tenantId)) throw denied();
        } else if (lock) {
            revisions.lock(revision.appId(), tenantId, revision.id()).orElseThrow(JdbcExecutionAuthority::denied);
        } else if (!sources.hasActiveGrant(revision.appId(), revision.dataSourceId(), tenantId)) {
            throw denied();
        }
    }

    private Selection select(Long appId, Long revisionId, Target target, boolean lock) {
        var chain = new LinkedHashSet<Long>();
        var templates = new ArrayList<Source>();
        var selected = source(appId, revisionId);
        var item = selected;
        var link = slots.find(item.revision()).orElseThrow(JdbcExecutionAuthority::denied);
        var selection = link;
        while (true) {
            if (!item.target().equals(target) || !chain.add(item.revision().id()) || chain.size() > 32
                    || !selection.bindingId().equals(link.bindingId())
                    || !selection.credentialRevisionId().equals(link.credentialRevisionId())) throw denied();
            if (link.templateRevisionId() == null) break;
            var template = source(appId, link.templateRevisionId());
            if (!template.dataSource().enabled() || !template.version().isExecutableWhenPinned()
                    || template.revision().metadataScope() == MetadataScope.TENANT
                            && !template.revision().owner().equals(item.revision().owner())) throw denied();
            templates.add(template);
            item = template;
            link = slots.find(item.revision()).orElseThrow(JdbcExecutionAuthority::denied);
        }
        if (!item.revision().id().equals(selection.credentialRevisionId())) throw denied();
        if (lock) {
            chain.stream().sorted().forEach(id -> lockRevision(source(appId, id)));
            return select(appId, revisionId, target, false);
        }
        return new Selection(selected, item, selection, List.copyOf(templates));
    }

    private Source source(Long appId, Long revisionId) {
        var revision = revisions.find(appId, revisionId).orElseThrow(JdbcExecutionAuthority::denied);
        if (revision.revoked() || revision.currentReference()) throw denied();
        var source = sources.findForAcquisition(appId, revision.dataSourceId())
                .filter(value -> value.owner().equals(revision.owner())).orElseThrow(JdbcExecutionAuthority::denied);
        var version = sources.findVersionForAcquisition(appId, revision.dataSourceId(), revision.dataSourceVersionId(),
                revision.dataSourceVersionDigest())
                .filter(value -> value.contentDigest().equals(revision.dataSourceVersionDigest()))
                .orElseThrow(JdbcExecutionAuthority::denied);
        return new Source(revision, source, version, resolver.managedTarget(version,
                new SecretContext(source.dataSourceId(), version.versionId(), source.owner()), revision));
    }

    private void lockRevision(Source source) {
        if (revisions.lockOwned(nativeOwner(source.revision()), source.revision().id())
                .filter(source.revision()::equals).isEmpty()) throw denied();
    }

    private CredentialBinding binding(Selection selection) {
        var revision = selection.credential().revision();
        var binding = bindings.find(owner(revision), selection.link().bindingId())
                .filter(value -> value.status() == CredentialBinding.Status.ACTIVE
                        && value.consumerScope().equals(owner(revision)) && value.consumer().equals(consumer(revision))
                        && PURPOSE.equals(value.purpose()) && value.scheme() == SCHEME && value.fixedMaterialVersion() != null
                        && value.consumerPolicy().equals(policy(revision, selection.credential().target())))
                .orElseThrow(JdbcExecutionAuthority::denied);
        records.find(binding.scope(), binding.credentialId())
                .filter(root -> root.status() == CredentialStatus.ACTIVE && root.kind() == CredentialKind.USERNAME_PASSWORD
                        && root.policyGeneration() == binding.policyGeneration()
                        && Objects.equals(binding.fixedMaterialVersion(), root.currentVersion())
                        && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt())))
                .orElseThrow(JdbcExecutionAuthority::denied);
        return binding;
    }

    private SecurityContext requireMaintainer(SecurityContext original, DataSourceConfigurationRevision revision) {
        var current = users.requireRecord(original, owner(revision), "read");
        if (!revision.appId().equals(current.appId())
                || !current.hasDataScope("data-exchange:data-source", io.saasforge.security.DataScopeType.ALL)
                || !current.hasPermission(ExchangePermissionCodes.DATA_SOURCE_CREATE)
                    && !current.hasPermission(ExchangePermissionCodes.DATA_SOURCE_UPDATE)
                || revision.metadataScope() == MetadataScope.APP && !current.isSuperAdmin()
                || revision.metadataScope() == MetadataScope.TENANT && !revision.tenantId().equals(current.tenantId())) throw denied();
        return current;
    }
}
