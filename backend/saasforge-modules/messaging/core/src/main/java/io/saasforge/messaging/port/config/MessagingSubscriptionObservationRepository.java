package io.saasforge.messaging.port.config;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
@FunctionalInterface
public interface MessagingSubscriptionObservationRepository { void upsert(MessagingSubscriptionObservation observation); }
