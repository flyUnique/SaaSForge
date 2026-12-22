package io.saasforge.app.messaging.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.BrokerDestinationSettings;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.SecretChange;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.KafkaAuthentication;
import io.saasforge.messaging.core.config.KafkaSecurityProtocol;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.RabbitDestination;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Duration;
import java.util.List;
import static io.saasforge.app.messaging.web.MessagingWebSupport.required;

public final class MessagingRequests {
    private MessagingRequests() { }
    private static void unknown() { throw new IllegalArgumentException("MESSAGING_UNKNOWN_FIELD"); }
    @Schema(name="MessagingProbeRequest")
    public record ProbeRequest(@Schema(type="string") Object revisionId) {
        Long revision() { return LongValueContract.positiveString(revisionId,"revisionId"); }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingVersionRequest")
    public record VersionRequest(@Schema(type="string") Object versionNo) {
        long version() { return LongValueContract.nonNegativeString(versionNo,"versionNo"); }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingActivationRequest")
    public record ActivationRequest(@Schema(type="string") Object versionNo,@Schema(type="string") Object revisionId) {
        long version() { return LongValueContract.nonNegativeString(versionNo,"versionNo"); }
        Long revision() { return LongValueContract.positiveString(revisionId,"revisionId"); }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingSettingsRequest")
    public record SettingsRequest(MessageBrokerType brokerType,List<String> endpoints,KafkaSecurityProtocol securityProtocol,
            KafkaAuthentication authentication,String producerGroup,Boolean tls,MessagingCredentialKind credentialKind,
            String virtualHost,String managementEndpoint,Integer timeoutSeconds) {
        BrokerConnectionSettings settings() {
            var timeout=Duration.ofSeconds(required(timeoutSeconds,"timeoutSeconds"));
            return switch(required(brokerType,"brokerType")) {
                case KAFKA -> {
                    if (producerGroup!=null || tls!=null || credentialKind!=null || virtualHost!=null || managementEndpoint!=null) throw new IllegalArgumentException("MESSAGING_BROKER_FIELD_MISMATCH");
                    yield new KafkaConnectionSettings(endpoints,required(securityProtocol,"securityProtocol"),required(authentication,"authentication"),timeout);
                }
                case ROCKETMQ -> {
                    if (securityProtocol!=null || authentication!=null || virtualHost!=null || managementEndpoint!=null) throw new IllegalArgumentException("MESSAGING_BROKER_FIELD_MISMATCH");
                    yield new RocketMqConnectionSettings(endpoints,producerGroup,required(tls,"tls"),required(credentialKind,"credentialKind"),timeout);
                }
                case RABBITMQ -> {
                    if (securityProtocol!=null || authentication!=null || producerGroup!=null || credentialKind!=null) throw new IllegalArgumentException("MESSAGING_BROKER_FIELD_MISMATCH");
                    yield new RabbitConnectionSettings(endpoints,virtualHost,required(tls,"tls"),timeout,managementEndpoint);
                }
            };
        }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingCredentialsRequest")
    public record CredentialsRequest(SecretChange change, @Schema(type="string") Object credentialId,
            @Schema(type="string") Object managementCredentialId) {
        CredentialUpdate update() {
            var operation = required(change, "credential change");
            if (operation != SecretChange.BIND && (credentialId != null || managementCredentialId != null)) {
                throw new IllegalArgumentException("MESSAGING_SECRET_CHANGE_INVALID");
            }
            return switch (operation) {
                case BIND -> CredentialUpdate.bind(LongValueContract.positiveString(credentialId, "credentialId"),
                        managementCredentialId == null ? null : LongValueContract.positiveString(managementCredentialId, "managementCredentialId"));
                case KEEP -> CredentialUpdate.keep();
                case CLEAR -> CredentialUpdate.clear();
            };
        }

        @JsonAnySetter public void reject(String name, Object value) { unknown(); }
    }

    @Schema(name="MessagingConnectionRequest")
    public record ConnectionRequest(String code,String name,SettingsRequest settings,CredentialsRequest credentials,@Schema(type="string") Object versionNo) {
        BrokerConnectionSettings connectionSettings() { return required(settings,"settings").settings(); }
        CredentialUpdate credentialUpdate() { return required(credentials,"credentials").update(); }
        long version() { return LongValueContract.nonNegativeString(versionNo,"versionNo"); }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingDestinationRequest")
    public record DestinationRequest(String topic,String tag,Integer delayLevel,String exchange,String routingKey) {
        BrokerDestinationSettings destination() {
            if (exchange!=null || routingKey!=null) {
                if (topic!=null || tag!=null || delayLevel!=null) throw new IllegalArgumentException("MESSAGING_DESTINATION_INVALID");
                return new RabbitDestination(exchange,routingKey);
            }
            return new TopicDestination(topic,tag,delayLevel);
        }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingBindingRequest")
    public record BindingRequest(String code,String name,String channelCode,String connectionScope,@Schema(type="string") Object connectionRevisionId,
            DestinationRequest destination,MessagePublishMode publishMode,@Schema(type="string") Object versionNo) {
        ConnectionRevisionReference reference() { return new ConnectionRevisionReference(MessagingWebSupport.referenceOwner(connectionScope),LongValueContract.positiveString(connectionRevisionId,"connectionRevisionId")); }
        BrokerDestinationSettings target() { return required(destination,"destination").destination(); }
        MessagePublishMode mode() { return required(publishMode,"publishMode"); }
        long version() { return LongValueContract.nonNegativeString(versionNo,"versionNo"); }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingConsumerSettingsRequest")
    public record ConsumerSettingsRequest(String consumerCode,String groupName,String queueName,String bindingKey,MessagingInitialPosition initialPosition,Integer concurrency) {
        SubscriptionSettings settings() { return new SubscriptionSettings(consumerCode,groupName,queueName,bindingKey,required(initialPosition,"initialPosition"),required(concurrency,"concurrency")); }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
    @Schema(name="MessagingSubscriptionRequest")
    public record SubscriptionRequest(String code,String name,String workerGroup,String bindingScope,@Schema(type="string") Object bindingRevisionId,
            ConsumerSettingsRequest settings,@Schema(type="string") Object versionNo) {
        BindingRevisionReference reference() { return new BindingRevisionReference(MessagingWebSupport.referenceOwner(bindingScope),LongValueContract.positiveString(bindingRevisionId,"bindingRevisionId")); }
        SubscriptionSettings consumerSettings() { return required(settings,"settings").settings(); }
        long version() { return LongValueContract.nonNegativeString(versionNo,"versionNo"); }
        @JsonAnySetter public void reject(String name,Object value) { unknown(); }
    }
}
