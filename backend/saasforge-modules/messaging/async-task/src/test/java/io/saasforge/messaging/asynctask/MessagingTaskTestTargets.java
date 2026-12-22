package io.saasforge.messaging.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Mechanism-test fixture only. Production task admission always uses a persisted pin. */
public final class MessagingTaskTestTargets {
    private MessagingTaskTestTargets() { }
    public static org.springframework.transaction.PlatformTransactionManager transactions() {
        return new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
            @Override protected Object doGetTransaction() { return new Object(); }
            @Override protected void doBegin(Object transaction,org.springframework.transaction.TransactionDefinition definition) { }
            @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { }
            @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
        };
    }
    public static AsyncJobTargetBindingService bindings() {
        var bindings=mock(AsyncJobTargetBindingService.class);
        when(bindings.restore(any())).thenAnswer(call -> target(call.getArgument(0)));
        when(bindings.accept(any())).thenAnswer(call -> target(((io.saasforge.asynctask.core.AsyncJobAdmission)call.getArgument(0)).job()));
        return bindings;
    }
    private static ResolvedMessageTarget target(AsyncJob job) {
        var owner=job.sourceAppId()==null?MetadataOwner.global():MetadataOwner.app(job.sourceAppId());
        return new ResolvedMessageTarget(new MessageTargetReference(owner,103L,101L,102L),
                new MessageChannel("async-job",MessageBrokerType.ROCKETMQ,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","saasforge-async-job","tag","async-job"))),owner,
                new RocketMqConnectionSettings(List.of("fixture:9876"),"fixture-producer",false,MessagingCredentialKind.NONE,Duration.ofSeconds(3)));
    }
}
