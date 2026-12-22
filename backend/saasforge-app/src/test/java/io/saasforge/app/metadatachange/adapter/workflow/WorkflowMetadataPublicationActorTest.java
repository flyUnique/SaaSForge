package io.saasforge.app.metadatachange.adapter.workflow;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowMetadataPublicationActorTest {
    @ParameterizedTest @EnumSource(WorkflowTemplateStatus.class)
    void onlyPublishedStatusUsesItsPersistedPublisher(WorkflowTemplateStatus status) {
        var publishedAt = Instant.parse("2026-10-02T10:00:00Z");
        var updatedAt = publishedAt.plusSeconds(60);
        var template = new WorkflowTemplate(101L, 2L, null, "flow", "Flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1,
                status, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, publishedAt, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowMetadataPublicationActorTest"), java.time.Instant.EPOCH));
        var repository = mock(WorkflowTemplateRepository.class);
        when(repository.findExactLatest(2L, null, "flow", false)).thenReturn(Optional.of(template));
        when(repository.findExactLatest(2L, null, "flow", true)).thenReturn(status == WorkflowTemplateStatus.PUBLISHED ? Optional.of(template) : Optional.empty());
        when(repository.findExactHistory(2L, null, "flow", 101L)).thenReturn(Optional.of(new WorkflowTemplateRepository.HistoryRevision(template, 2, updatedAt, 42L)));
        var context = new SecurityContext(new TenantContext(9L, "t", "ADMIN", "Tenant", 1), new AppContext(2L, "app", "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 99L, "Reader", "INTERNAL"), Set.of(), Set.of("workflow:template:edit"), List.of(new io.saasforge.security.SecurityDataScope("workflow:template", io.saasforge.security.DataScopeType.ALL, null)), "trace");
        var result = new WorkflowTemplateMetadataVersionProvider(repository, new MetadataSnapshotCodec()).get(context, new MetadataIdentity(MetadataScope.APP, 2L, "WORKFLOW_TEMPLATE", "flow"), 101L);
        assertThat(result.changedBy()).isEqualTo(status == WorkflowTemplateStatus.PUBLISHED ? 42L : null);
        assertThat(result.changedAt()).isEqualTo(status == WorkflowTemplateStatus.PUBLISHED ? publishedAt : updatedAt);
    }
}
