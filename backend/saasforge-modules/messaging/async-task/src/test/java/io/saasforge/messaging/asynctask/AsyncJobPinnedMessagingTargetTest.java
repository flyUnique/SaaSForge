package io.saasforge.messaging.asynctask;

import io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobAdmission;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.asynctask.core.AsyncJobMessageTarget;
import io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService;
import io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.port.MessagePublisher;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsyncJobPinnedMessagingTargetTest {
    private final AtomicLong ids=new AtomicLong(1000);
    private final Clock clock=Clock.fixed(Instant.EPOCH,java.time.ZoneOffset.UTC);
    private final Map<Long,AsyncJob> jobs=new HashMap<>();
    private final Map<Long,AsyncJobMessageTarget> pins=new HashMap<>();
    private final Map<MessageTargetReference,ResolvedMessageTarget> known=new HashMap<>();
    private final AtomicReference<ResolvedMessageTarget> current=new AtomicReference<>();
    private final List<MessagePublishCommand> messages=new ArrayList<>();
    private final AsyncJobRepository repository=mock(AsyncJobRepository.class);
    private final AsyncJobMessageTargetRepository bindings=mock(AsyncJobMessageTargetRepository.class);
    private final MessagingTargetResolver resolver=mock(MessagingTargetResolver.class);
    private final MessagePublisher messagePublisher=mock(MessagePublisher.class);
    private final TransactionTemplate transactions=new TransactionTemplate(new Transactions());
    private final List<io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider> providers = new ArrayList<>();
    private AsyncJobTargetBindingService targets;
    private MessagingAsyncJobMessagePublisher publisher;
    private AsyncJobService service;
    private void initialize() {
        doAnswer(call -> { var job=(AsyncJob)call.getArgument(0);jobs.put(job.jobId(),job);return null; }).when(repository).insert(any());
        when(repository.lockById(any(),any(),any(),any())).thenAnswer(call -> Optional.ofNullable(jobs.get(call.getArgument(3))));
        when(bindings.find(any(),any(),any(),any())).thenAnswer(call -> Optional.ofNullable(pins.get(call.getArgument(3))));
        doAnswer(call -> { var target=(AsyncJobMessageTarget)call.getArgument(0);pins.put(target.jobId(),target);return null; }).when(bindings).insert(any());
        when(resolver.resolve(any(),any())).thenAnswer(call -> current.get());
        when(resolver.restore(any(),any(),any(),any())).thenAnswer(call -> known.get(call.getArgument(3)));
        when(messagePublisher.publishRequired(any())).thenAnswer(call -> { messages.add(call.getArgument(0));return null; });
        targets=new AsyncJobTargetBindingService(bindings,repository,resolver,clock,ids::incrementAndGet,providers);
        publisher=new MessagingAsyncJobMessagePublisher(messagePublisher,JsonMapper.builder().build(),targets,transactions);
        service=new AsyncJobService(repository,ids::incrementAndGet,clock,new MqAsyncJobTrigger(publisher));
        current.set(target(101L));
    }
    @Test void retriesRestoreTheFirstTargetWhileNewJobsUseTheNewDefault() {
        initialize();var original=submit();var accepted=pins.get(original.jobId()).target();current.set(target(201L));
        publisher.publish(original);var recent=submit();
        assertThat(pins.get(original.jobId()).target()).isEqualTo(accepted);
        assertThat(pins.get(recent.jobId()).target()).isNotEqualTo(accepted);
        assertThat(messages).hasSize(3);
        assertThat(((MessageTargetSelector.AdmittedTarget)messages.get(1).targetSelector()).reference()).isEqualTo(accepted);
        assertThat(((MessageTargetSelector.AdmittedTarget)messages.get(2).targetSelector()).reference()).isEqualTo(pins.get(recent.jobId()).target());
    }
    @Test void missingHistoricalBindingCannotBeGuessedFromCurrentDefaults() {
        initialize();var legacy=AsyncJob.create(command(),9001L,AsyncJobRequester.system(),"trace",Instant.EPOCH);jobs.put(legacy.jobId(),legacy);
        assertThatThrownBy(() -> publisher.publish(legacy)).hasMessageContaining("NOT_ADMITTED");
        assertThat(messages).isEmpty();assertThat(pins).isEmpty();verify(resolver,never()).resolve(any(),any());
    }
    @Test void consumerCannotExecuteATaskTriggeredThroughAnotherTarget() {
        initialize();var job=submit();var wrong=target(201L);var worker=mock(AsyncJobWorker.class);
        when(worker.findById(job.jobId())).thenReturn(Optional.of(job));
        var sent=messages.getFirst();
        var misrouted=sent.toEnvelope("msg",MessageBrokerType.KAFKA,Instant.EPOCH,wrong.reference());
        var original=sent.toEnvelope("msg",MessageBrokerType.KAFKA,Instant.EPOCH,pins.get(job.jobId()).target());
        when(bindings.hasDispatchedFrame(original)).thenReturn(true);
        var handler=new AsyncJobMessageHandler(worker,JsonMapper.builder().build(),targets,null);
        assertThatThrownBy(() -> handler.handle(misrouted))
                .hasMessageContaining("TARGET_MISMATCH");
        verify(worker,never()).runById(any());
        handler.handle(original);
        verify(worker).runById(job.jobId());
    }
    @Test void systemSelectionRequiresExactlyOneProviderAndRestorationDoesNotReauthorize() {
        var checked = new java.util.concurrent.atomic.AtomicInteger();
        providers.add(new io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider() {
            public boolean supports(AsyncJob job) { return job.jobType().equals("fixture-job"); }
            public MessageTargetSelector select(AsyncJobAdmission admission) {
                checked.incrementAndGet();
                return new MessageTargetSelector.ConfiguredTarget("primary", (command, code) -> { });
            }
        });
        initialize();
        var job = submitConfigured();
        var selector = org.mockito.ArgumentCaptor.forClass(MessageTargetSelector.class);
        verify(resolver).resolve(any(), selector.capture());
        assertThat(selector.getValue()).isInstanceOf(MessageTargetSelector.ConfiguredTarget.class);
        assertThat(checked).hasValue(1);
        publisher.publish(job);
        assertThat(checked).hasValue(1);
    }
    @Test void absentOrAmbiguousProvidersDenySystemFirstAdmission() {
        initialize();
        assertThatThrownBy(this::submitConfigured).hasMessageContaining("CONFIGURED_TARGET_AUTHORITY");
        assertThat(pins).isEmpty();
        var provider = new io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider() {
            public boolean supports(AsyncJob job) { return true; }
            public MessageTargetSelector select(AsyncJobAdmission admission) { throw new AssertionError("ambiguous provider must not run"); }
        };
        providers.add(provider); providers.add(provider); initialize();
        assertThatThrownBy(this::submitConfigured).hasMessageContaining("CONFIGURED_TARGET_AUTHORITY");
        assertThat(pins).isEmpty();
    }
    private AsyncJob submitConfigured() {
        var context = io.saasforge.security.SecurityContext.systemExecution(
                new io.saasforge.security.TenantContext(1L,"fixture","ORGANIZATION","Fixture",1),
                new io.saasforge.security.AppContext(11L,"fixture","Fixture",1),"trace","event:fixture");
        return transactions.execute(status -> service.submit(command().withTriggerReference("primary"), AsyncJobRequester.fromSecurityContext(context), context));
    }
    private AsyncJob submit() { return transactions.execute(status -> service.submit(command())); }
    private SubmitAsyncJobCommand command() { return new SubmitAsyncJobCommand(1L,11L,"fixture-job","fixture","object",Map.of(),3,null,AsyncJobTriggerMode.MQ,0,null); }
    private ResolvedMessageTarget target(Long id) {
        var owner=MetadataOwner.app(11L);var target=new ResolvedMessageTarget(new MessageTargetReference(owner,id+2,id,id+1),
                new MessageChannel("async-job",MessageBrokerType.KAFKA,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","jobs"))),owner,
                new KafkaConnectionSettings(List.of("fixture-"+id+":9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3)));
        known.put(target.reference(),target);return target;
    }
    private static final class Transactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction,TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
