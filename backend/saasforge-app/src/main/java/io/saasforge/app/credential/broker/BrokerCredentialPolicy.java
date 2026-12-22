package io.saasforge.app.credential.broker;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class BrokerCredentialPolicy {
    public static final String TYPE = "MESSAGING_KAFKA";
    public static final String PURPOSE = "BROKER_CONNECTION";
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.USERNAME_PASSWORD;

    public enum Slot {
        KAFKA(MessageBrokerType.KAFKA, TYPE, PURPOSE, SCHEME),
        ROCKETMQ(MessageBrokerType.ROCKETMQ, "MESSAGING_ROCKETMQ", PURPOSE, CredentialAuthenticationScheme.ROCKETMQ_ACL),
        RABBITMQ_AMQP(MessageBrokerType.RABBITMQ, "MESSAGING_RABBITMQ_AMQP", PURPOSE, SCHEME),
        RABBITMQ_MANAGEMENT(MessageBrokerType.RABBITMQ, "MESSAGING_RABBITMQ_MANAGEMENT",
                "BROKER_TOPOLOGY_READ", CredentialAuthenticationScheme.BASIC);

        private final MessageBrokerType broker;
        private final String consumerType;
        private final String purpose;
        private final CredentialAuthenticationScheme scheme;

        Slot(MessageBrokerType broker, String consumerType, String purpose, CredentialAuthenticationScheme scheme) {
            this.broker = broker;
            this.consumerType = consumerType;
            this.purpose = purpose;
            this.scheme = scheme;
        }

        public MessageBrokerType broker() { return broker; }
        public String consumerType() { return consumerType; }
        public String purpose() { return purpose; }
        public CredentialAuthenticationScheme scheme() { return scheme; }

        public boolean applies(BrokerConnectionSettings settings) {
            return settings.brokerType() == broker && settings.credentialKind() != MessagingCredentialKind.NONE
                    && (this != RABBITMQ_MANAGEMENT || ((RabbitConnectionSettings) settings).managementEndpoint() != null);
        }

        public CredentialConsumerRef consumer(MessagingConnectionRevision revision) {
            return new CredentialConsumerRef(consumerType, revision.id());
        }

        public CredentialConsumerPolicy policy(MessagingConnectionRevision revision) {
            return policy(revision.connectionId(), revision.id(), revision.settings());
        }

        CredentialConsumerPolicy policy(Long connectionId, Long revisionId, BrokerConnectionSettings settings) {
            if (!applies(settings)) throw new IllegalArgumentException("MESSAGING_CREDENTIAL_PURPOSE_MISMATCH");
            if (this == KAFKA) {
                return BrokerCredentialPolicy.policy(connectionId, revisionId, (KafkaConnectionSettings) settings);
            }
            CredentialTarget target = switch (this) {
                case ROCKETMQ -> {
                    var rocket = (RocketMqConnectionSettings) settings;
                    if (rocket.tls()) throw new IllegalArgumentException("RocketMQ per-connection TLS is unavailable");
                    yield CredentialTarget.rocketMq("ACL_1", rocket.endpoints().stream().map(BrokerCredentialPolicy::socket).toList());
                }
                case RABBITMQ_AMQP -> {
                    var rabbit = (RabbitConnectionSettings) settings;
                    var parts = new ArrayList<>(List.of("rabbitmq-amqp-v1", rabbit.virtualHost(),
                            rabbit.tls() ? "JVM_TRUST_HOSTNAME" : "NO_TLS"));
                    rabbit.endpoints().stream().map(BrokerCredentialPolicy::socketIdentity).distinct().sorted().forEach(parts::add);
                    yield new CredentialTarget(CredentialTarget.Kind.BROKER, Sha256Digests.framed(parts.toArray(String[]::new)));
                }
                case RABBITMQ_MANAGEMENT -> {
                    var rabbit = (RabbitConnectionSettings) settings;
                    var endpoint = URI.create(rabbit.managementEndpoint());
                    int port = endpoint.getPort() >= 0 ? endpoint.getPort() : "https".equals(endpoint.getScheme()) ? 443 : 80;
                    yield new CredentialTarget(CredentialTarget.Kind.BROKER, Sha256Digests.framed("rabbitmq-management-read-v1",
                            endpoint.getScheme(), endpoint.getHost().toLowerCase(Locale.ROOT), Integer.toString(port), rabbit.virtualHost()));
                }
                case KAFKA -> throw new IllegalStateException("Kafka policy was already resolved");
            };
            return new CredentialConsumerPolicy(target, revisionId,
                    Sha256Digests.framed("messaging-broker-revision-v1", consumerType, connectionId.toString(), target.identity()));
        }

        public CredentialMaterial adopt(BrokerCredentials credentials) {
            if (this == ROCKETMQ && credentials.kind() == MessagingCredentialKind.ACCESS_KEY) {
                return new CredentialMaterial.RocketMqAcl(credentials.principal(), credentials.secret());
            }
            if (this != ROCKETMQ && credentials.kind() == MessagingCredentialKind.USERNAME_PASSWORD) {
                return new CredentialMaterial.UsernamePassword(credentials.principal(), credentials.secret());
            }
            throw new IllegalArgumentException("MESSAGING_CREDENTIAL_KIND_MISMATCH");
        }

        BrokerCredentials sdkCredentials(CredentialMaterial material) {
            if (this == ROCKETMQ && material instanceof CredentialMaterial.RocketMqAcl acl) {
                return new BrokerCredentials(MessagingCredentialKind.ACCESS_KEY, acl.accessKey(), acl.secretKey());
            }
            if (this != ROCKETMQ && material instanceof CredentialMaterial.UsernamePassword password) {
                return new BrokerCredentials(MessagingCredentialKind.USERNAME_PASSWORD, password.username(), password.password());
            }
            throw new IllegalArgumentException("MESSAGING_CREDENTIAL_KIND_MISMATCH");
        }

        static Slot primary(BrokerConnectionSettings settings) {
            return switch (settings.brokerType()) {
                case KAFKA -> KAFKA;
                case ROCKETMQ -> ROCKETMQ;
                case RABBITMQ -> RABBITMQ_AMQP;
            };
        }
    }

    private static URI socket(String endpoint) { return URI.create("tcp://" + endpoint); }

    private static String socketIdentity(String endpoint) {
        URI address = socket(endpoint);
        return address.getHost().toLowerCase(Locale.ROOT) + ":" + address.getPort();
    }

    private BrokerCredentialPolicy() { }

    public static CredentialScope owner(MessagingConnectionRevision revision) {
        return new CredentialScope(revision.owner().scope(), revision.owner().appId(), null);
    }

    static CredentialConsumerPolicy policy(Long connectionId, Long revisionId, KafkaConnectionSettings settings) {
        var identity = new ArrayList<String>();
        identity.add("kafka-native-target-v1");
        identity.add(settings.securityProtocol().name());
        identity.add(settings.authentication().protocolName());
        identity.add(settings.securityProtocol().name().endsWith("SSL") ? "JVM_TRUST_HOSTNAME" : "NO_TLS");
        settings.endpoints().stream().map(BrokerCredentialPolicy::socketIdentity).distinct().sorted().forEach(identity::add);
        String target = Sha256Digests.framed(identity.toArray(String[]::new));
        return new CredentialConsumerPolicy(new CredentialTarget(CredentialTarget.Kind.BROKER, target), revisionId,
                Sha256Digests.framed("messaging-kafka-revision-v1", connectionId.toString(), target));
    }
}
