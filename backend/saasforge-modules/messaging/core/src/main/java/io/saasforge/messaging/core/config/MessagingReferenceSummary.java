package io.saasforge.messaging.core.config;

/** Retained task target facts are historical references, never proof that Broker backlog is drained. */
public record MessagingReferenceSummary(long pendingOutbox,long retainedTaskTargets,long activeSubscriptions,String brokerBacklog) {
    public MessagingReferenceSummary {
        if (pendingOutbox<0 || retainedTaskTargets<0 || activeSubscriptions<0 || !"UNKNOWN".equals(brokerBacklog)) throw new IllegalArgumentException("invalid messaging reference summary");
    }
}
