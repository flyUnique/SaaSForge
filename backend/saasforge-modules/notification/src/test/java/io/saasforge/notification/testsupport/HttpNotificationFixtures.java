package io.saasforge.notification.testsupport;

import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpPhase;
import io.saasforge.notification.domain.http.NotificationHttpReconciliation;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.TransactionDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class HttpNotificationFixtures {
    private HttpNotificationFixtures() { }
    /** Models the dedicated cleanup SQL's one-version erasure, without adding test methods to production records. */
    public static io.saasforge.notification.domain.MessageDelivery erasedByCleanup(io.saasforge.notification.domain.MessageDelivery source) {
        try {
            var components=source.getClass().getRecordComponents();
            var types=new Class<?>[components.length];var values=new Object[components.length];
            for (int i=0;i<components.length;i++) {
                types[i]=components[i].getType();values[i]=components[i].getAccessor().invoke(source);
                values[i]=switch (components[i].getName()) {
                    case "subjectSnapshot","providerErrorMessage","nextRetryAt" -> null;
                    case "bodySnapshot" -> "[REDACTED]";
                    case "channelPayloadSnapshot" -> io.saasforge.notification.application.NotificationSecretCodec.ERASED;
                    case "providerErrorCode" -> "NOTIFICATION_SECRET_EXPIRED";
                    case "versionNo" -> source.versionNo()+1;
                    default -> values[i];
                };
            }
            return source.getClass().getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    public static final class Transactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction,TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
    public static final class Ledger implements NotificationHttpRepository {
        public NotificationHttpDelivery binding;
        public final List<NotificationHttpAttempt> calls = new ArrayList<>();
        public final List<NotificationHttpReconciliation> decisions = new ArrayList<>();
        @Override public List<JobBinding> findJobBindings(Long app, Long tenant, List<Long> ids) {
            return ids.stream().distinct().flatMap(id -> findDelivery(app, tenant, id).stream())
                    .map(item -> new JobBinding(item.deliveryId(), item.activeJobId())).toList();
        }
        @Override public Optional<NotificationHttpDelivery> findDelivery(Long app,Long tenant,Long delivery) {
            return Optional.ofNullable(binding).filter(b -> b.sourceAppId().equals(app) && b.tenantId().equals(tenant) && b.deliveryId().equals(delivery));
        }
        @Override public Optional<NotificationHttpDelivery> lockDelivery(Long app,Long tenant,Long delivery) { return findDelivery(app,tenant,delivery); }
        @Override public void insertDelivery(NotificationHttpDelivery value) { if(binding!=null) throw new IllegalStateException(); binding=value; }
        @Override public void updateDelivery(NotificationHttpDelivery value,long version) {
            if(binding==null || binding.versionNo()!=version || !binding.id().equals(value.id())) throw new IllegalStateException(); binding=value;
        }
        @Override public List<NotificationHttpAttempt> attempts(Long app,Long tenant,Long id) {
            return calls.stream().filter(a -> a.sourceAppId().equals(app) && a.tenantId().equals(tenant) && a.bindingId().equals(id)).toList();
        }
        @Override public void insertAttempt(NotificationHttpAttempt value) {
            if(calls.stream().anyMatch(a -> a.callToken().equals(value.callToken()) || a.jobId().equals(value.jobId()) && a.physicalAttempt()==value.physicalAttempt())) throw new IllegalStateException(); calls.add(value);
        }
        @Override public void updateAttempt(NotificationHttpAttempt value,NotificationHttpPhase expected) {
            int i=-1; for(int n=0;n<calls.size();n++) if(calls.get(n).id().equals(value.id())) i=n;
            if(i<0 || calls.get(i).phase()!=expected) throw new IllegalStateException(); calls.set(i,value);
        }
        @Override public Optional<NotificationHttpReconciliation> findAction(Long app,Long tenant,Long id,String key) {
            return actions(app,tenant,id).stream().filter(a -> a.actionKey().equals(key)).findFirst();
        }
        @Override public List<NotificationHttpReconciliation> actions(Long app,Long tenant,Long id) {
            return decisions.stream().filter(a -> a.sourceAppId().equals(app) && a.tenantId().equals(tenant) && a.bindingId().equals(id)).toList();
        }
        @Override public void insertAction(NotificationHttpReconciliation value) { decisions.add(value); }
    }
}
