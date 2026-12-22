package io.saasforge.messaging.autoconfigure;
import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;
@ConfigurationProperties("saasforge.messaging.clients")
public class MessagingClientProperties {
    private int maxProducers=32;
    private Duration idleTimeout=Duration.ofMinutes(5);
    private int maxConsumers=64;
    private int subscriptionBatchSize=32;
    private Duration stopTimeout=Duration.ofSeconds(5);
    private Duration reconcileInterval=Duration.ofSeconds(2);
    public int getMaxConsumers() { return maxConsumers; }
    public void setMaxConsumers(int value) { maxConsumers=value; }
    public int getSubscriptionBatchSize() { return subscriptionBatchSize; }
    public void setSubscriptionBatchSize(int value) { subscriptionBatchSize=value; }
    public Duration getStopTimeout() { return stopTimeout; }
    public void setStopTimeout(Duration value) { stopTimeout=value; }
    public Duration getReconcileInterval() { return reconcileInterval; }
    public void setReconcileInterval(Duration value) { reconcileInterval=value; }
    public int getMaxProducers() { return maxProducers; }
    public void setMaxProducers(int value) { maxProducers=value; }
    public Duration getIdleTimeout() { return idleTimeout; }
    public void setIdleTimeout(Duration value) { idleTimeout=value; }
}
