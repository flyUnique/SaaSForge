package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.json.JacksonWorkflowCompiledPayloadCodec;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateCompilationGuard;
import io.saasforge.workflow.adapter.transaction.WorkflowReleaseTransactionFixtures;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowPortableInstallationTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @ParameterizedTest @ValueSource(longs = {22L, 23L})
    void completeTargetCompilationPreservesTheAuthorDraftAndRestoresOnlyTheInstalledSelection(long app) {
        for (Long tenant : new Long[]{null, 31L}) {
            var original = WorkflowReleaseFixtures.context(app, 31L, io.saasforge.security.PrincipalType.SYS_USER, 77L);
            var owner = new NativeMetadataOwner(tenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, tenant);
            var repository = new InMemoryWorkflowTemplateRepository();
            var author = WorkflowReleaseFixtures.linearGraph(app, tenant, 901L);
            repository.insert(author);
            var compiler = WorkflowReleaseFixtures.compiler();
            var manager = WorkflowReleaseFixtures.service(repository, compiler, new SpringWorkflowTemplateCompilationGuard(),
                    WorkflowTemplateReleaseFinalizer.unavailable());
            var authority = mock(MetadataOwnerAuthorizationPort.class);
            when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call ->
                    new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), tenant == null ? null : "tenant", true));
            var journal = new MemoryJournal();
            var instances = mock(io.saasforge.workflow.port.WorkflowInstanceRepository.class);
            var hasher = new WorkflowTemplateContentHasher();
            var transactions = new TransactionTemplate(new WorkflowReleaseTransactionFixtures.RecordingTransactionManager());
            transactions.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
            var service = new WorkflowTemplateInstallationService(repository, manager, authority, journal,
                    new JacksonWorkflowCompiledPayloadCodec(new tools.jackson.databind.json.JsonMapper(), hasher),
                    new WorkflowTemplateTransitionValidator(repository), instances,
                    new io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateLifecycleTransactionGuard(), hasher, WorkflowReleaseFixtures.CLOCK, transactions);
            var before = service.inspect(original, owner, author.flowCode());
            var content = WorkflowTemplateInstallationService.Content.of(author);
            var prepared = service.prepare(original, owner, new NativeInstallationReference(501L, 1, "a".repeat(64)), content, TEST_EXECUTION_FENCE);
            var baseline = service.inspect(original, owner, author.flowCode());
            assertThat(baseline.projection()).isEqualTo(before.projection());
            assertThat(repository.findCurrentPublished(app, 31L, author.flowCode())).isEmpty();
            assertThat(prepared.compiled().compiledPayload()).isNotEmpty();
            assertThat(prepared.targetVersion()).isEqualTo(8);
            assertThat(service.describePreparation(original, owner, prepared.reference(), author.flowCode()).targetId()).isEqualTo(prepared.targetId());
            assertThat(service.preparationCounter(original, prepared)).isEqualTo(1);
            assertThatThrownBy(() -> service.describePreparation(original, owner, new NativeInstallationReference(501L, 1, "b".repeat(64)), author.flowCode()))
                    .isInstanceOf(RuntimeException.class);
            var applied = transactions.execute(status -> service.publish(original, prepared, baseline));
            assertThat(repository.findExactByVersion(app, tenant, author.flowCode(), 7)).contains(author);
            var selected = repository.findExactLatest(app, tenant, author.flowCode(), true).orElseThrow();
            assertThat(WorkflowTemplateInstallationService.Content.of(selected)).isEqualTo(content);
            assertThat(selected.compiledPayload()).isEqualTo(new JacksonWorkflowCompiledPayloadCodec(new tools.jackson.databind.json.JsonMapper(), hasher).encode(prepared.compiled()));
            assertThat(selected.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
            assertThat(applied.before().projection()).isEqualTo(before.projection());
            if (tenant == null) when(instances.existsActiveByAppTemplate(app, author.flowCode(), 8)).thenReturn(true);
            else when(instances.existsActiveByTemplate(app, tenant, author.flowCode(), 8)).thenReturn(true);
            assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, prepared, selected.id(), applied.after(), before.projection())))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class).hasMessageContaining("Active workflow runs");
            assertThat(repository.findExactLatest(app, tenant, author.flowCode(), true)).contains(selected);
            if (tenant == null) when(instances.existsActiveByAppTemplate(app, author.flowCode(), 8)).thenReturn(false);
            else when(instances.existsActiveByTemplate(app, tenant, author.flowCode(), 8)).thenReturn(false);
            org.mockito.Mockito.doReturn(null).when(authority).requireAllowed(any(), any(), anyString());
            assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, prepared, selected.id(), applied.after(), before.projection())))
                    .isInstanceOf(RuntimeException.class);
            org.mockito.Mockito.doAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), tenant == null ? null : "tenant", true))
                    .when(authority).requireAllowed(any(), any(), anyString());
            var restored = transactions.execute(status -> service.restore(original, prepared, selected.id(), applied.after(), before.projection()));
            var archived = repository.findExactByVersion(app, tenant, author.flowCode(), 8).orElseThrow();
            assertThat(archived.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
            assertThat(archived.audit().versionNo()).isEqualTo(3);
            assertThat(restored.projection()).isEqualTo(before.projection());
            assertThat(repository.findExactByVersion(app, tenant, author.flowCode(), 7)).contains(author);
            assertThat(service.export(original, owner, author.flowCode(), 8)).isEqualTo(content);
            assertThatThrownBy(() -> transactions.execute(status -> service.restore(original, prepared, selected.id(), restored, before.projection())))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    static final class MemoryJournal implements NativeInstallationJournal {
        private final java.util.List<Fact> facts = new java.util.ArrayList<>();
        @Override public void lock(Key key) { }
        @Override public long append(io.saasforge.security.SecurityContext original, Fact fact) {
            if (facts.stream().anyMatch(value -> value.key().equals(fact.key()) && value.reference().equals(fact.reference())
                    && value.action() == fact.action())) throw new IllegalStateException("duplicate action");
            facts.add(fact);
            return facts.size();
        }
        @Override public Optional<Fact> findRestorationByState(Key key, String digest) {
            return facts.stream().filter(fact -> fact.key().equals(key) && fact.action() == Action.RESTORE
                    && fact.afterStateDigest().equals(digest)).findFirst();
        }
        @Override public Optional<Fact> findPreparation(Key key, NativeInstallationReference reference) {
            return facts.stream().filter(value -> value.key().equals(key) && value.reference().equals(reference) && value.action() == Action.PREPARE).findFirst();
        }
        @Override public Optional<Fact> findInstallation(Key key, NativeInstallationReference reference, Long versionId) {
            if (facts.stream().anyMatch(value -> value.key().equals(key) && value.reference().equals(reference) && value.action() == Action.RESTORE)) return Optional.empty();
            return facts.stream().filter(fact -> fact.key().equals(key) && fact.reference().equals(reference) && fact.versionId().equals(versionId) && fact.action() == Action.INSTALL).findFirst();
        }
    }
}
