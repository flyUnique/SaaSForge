package io.saasforge.workflow.adapter.transaction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.adapter.json.JacksonWorkflowCompiledPayloadCodec;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;

import java.time.Clock;

/** Real Spring interception/state, not a database or a transactional in-memory repository. */
public final class WorkflowReleaseTransactionFixtures {
    private WorkflowReleaseTransactionFixtures() { }
    public static <T> T proxy(Class<T> port, T target, RecordingTransactionManager transactions) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return port.cast(factory.getProxy());
    }
    public static WorkflowTemplateReleaseFinalizer finalizer(WorkflowTemplateRepository repository, WorkflowInstanceRepository instances,
            WorkflowTemplateTransitionValidator recorder, Clock clock) {
        return proxy(WorkflowTemplateReleaseFinalizer.class, adapter(repository, instances, recorder, clock), new RecordingTransactionManager());
    }
    public static SpringTransactionalWorkflowTemplateReleaseFinalizer adapter(WorkflowTemplateRepository repository,
            WorkflowInstanceRepository instances, WorkflowTemplateTransitionValidator recorder, Clock clock) {
        var hasher = new WorkflowTemplateContentHasher();
        return new SpringTransactionalWorkflowTemplateReleaseFinalizer(repository, hasher,
                new JacksonWorkflowCompiledPayloadCodec(new tools.jackson.databind.json.JsonMapper(), hasher), clock, recorder, instances,
                new SpringWorkflowTemplateLifecycleTransactionGuard());
    }
    public static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private final ThreadLocal<State> current = new ThreadLocal<>();
        public int begins;
        public int commits;
        public int rollbacks;
        public int rollbackOnlySignals;
        public Object current() { return current.get(); }
        @Override protected Object doGetTransaction() { return current.get() == null ? new State() : current.get(); }
        @Override protected boolean isExistingTransaction(Object transaction) { return ((State) transaction).active; }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            var state = (State) transaction;
            state.active = true;
            current.set(state);
            begins++;
        }
        @Override protected void doCommit(DefaultTransactionStatus status) { commits++; }
        @Override protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
        @Override protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            ((State) status.getTransaction()).rollbackOnly = true;
            rollbackOnlySignals++;
        }
        @Override protected void doCleanupAfterCompletion(Object transaction) { current.remove(); }
        private static final class State implements SmartTransactionObject {
            boolean active;
            boolean rollbackOnly;
            public boolean isRollbackOnly() { return rollbackOnly; }
            public void flush() { }
        }
    }
}
