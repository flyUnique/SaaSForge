package io.saasforge.notification.adapter.memory;


import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataAccessPolicy;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.CreateMessageEventRuleCommand;
import io.saasforge.notification.application.MessageEventRulePublicationCoordinator;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Unit-only metadata storage; publication behavior remains the real application coordinator. */
public final class MessageEventRulePublicationFixture {
    private MessageEventRulePublicationFixture() { }
    public static MessageEventRulePublicationCoordinator create(NotificationRepository runtime, Clock clock) {
        var heads = mock(MetadataPublicationHeadRepository.class);
        var history = mock(MetadataRevisionRepository.class);
        var recorder = mock(MetadataChangeRecorder.class);
        Map<MetadataIdentity, MetadataPublicationHead> pointers = new LinkedHashMap<>();
        Map<Long, MetadataRevision> revisions = new LinkedHashMap<>();
        var ids = new AtomicLong(100000);
        when(heads.find(any())).thenAnswer(call -> Optional.ofNullable(pointers.get(call.getArgument(0))));
        when(heads.findAll(any())).thenAnswer(call -> ((List<MetadataIdentity>) call.getArgument(0)).stream().map(pointers::get).filter(Objects::nonNull).toList());
        doAnswer(call -> { MetadataPublicationHead head = call.getArgument(0); pointers.put(head.identity(), head); return null; }).when(heads).stage(any(), anyLong());
        doAnswer(call -> { MetadataPublicationHead head = call.getArgument(0); pointers.put(head.identity(), head); return null; }).when(heads).publish(any(), any(), anyLong(), any(), any());
        when(history.currentAppVersion(any(), any(), any())).thenAnswer(call -> current(revisions, new MetadataIdentity(io.saasforge.metadata.MetadataScope.APP, call.getArgument(0), call.getArgument(1), call.getArgument(2))));
        when(history.currentTenantVersion(any(), any(), any(), any())).thenAnswer(call -> current(revisions, new MetadataIdentity(io.saasforge.metadata.MetadataScope.TENANT, call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3))));
        when(history.findApp(any(), any(), any(), any())).thenAnswer(call -> Optional.ofNullable(revisions.get(call.getArgument(3))));
        when(history.findTenant(any(), any(), any(), any(), any())).thenAnswer(call -> Optional.ofNullable(revisions.get(call.getArgument(4))));
        when(recorder.append(any(), any())).thenAnswer(call -> {
            SecurityContext context = call.getArgument(0); MetadataChangeCommand command = call.getArgument(1); long id = ids.incrementAndGet();
            var revision = new MetadataRevision(id, command.identity(), command.expectedVersion() + 1, null, command.operation(), command.snapshot(), null,
                    context.actor().actorId(), context.appId(), context.tenantId(), clock.instant(), null, null, Long.toString(id), null);
            revisions.put(id, revision); return revision;
        });
        if (runtime instanceof InMemoryNotificationRepository memory) {
            var schema = new MessageEventRuleMetadataSchema(new MetadataSnapshotCodec());
            memory.editorialProjection = rule -> {
                var head = pointers.get(MessageEventRulePublicationCoordinator.identity(rule));
                if (head == null) return rule;
                var revision = revisions.get(head.latestRevisionId());
                return schema.project(rule, revision.snapshot(), revision.changedBy(), revision.changedAt());
            };
        }
        return new MessageEventRulePublicationCoordinator(runtime, heads, history, recorder, new MessageEventRuleMetadataSchema(new MetadataSnapshotCodec()),
                new MessageEventRuleMetadataAccessPolicy((context, request) -> context.hasPermission(request.permissionCode()) ? PermissionDecision.allowed() : PermissionDecision.denied("DENIED", "Denied")), clock);
    }
    private static long current(Map<Long, MetadataRevision> revisions, MetadataIdentity identity) {
        return revisions.values().stream().filter(row -> row.identity().equals(identity)).mapToLong(MetadataRevision::versionNo).max().orElse(0);
    }
    public static MessageEventRule createPublished(NotificationApplicationService service, CreateMessageEventRuleCommand command) {
        var draft = service.createEventRule(command);
        var head = service.eventRulePublication(command.context(), draft);
        return service.publishEventRule(command.context(), draft.id(), draft.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString());
    }
}
