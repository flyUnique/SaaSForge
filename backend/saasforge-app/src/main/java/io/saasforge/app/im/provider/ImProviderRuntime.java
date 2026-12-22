package io.saasforge.app.im.provider;

import io.saasforge.app.im.provider.command.ImProviderCommands;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.app.im.web.ImIngressService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImVerifiedChannelProof;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class ImProviderRuntime implements AutoCloseable {
    private static final Duration LEASE = Duration.ofSeconds(90);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(15);
    private static final int LOCAL_CONNECTIONS = 32;
    private static final Set<String> TERMINAL_DENIALS = Set.of("IM_EXTERNAL_BINDING_DENIED", "IM_IDENTITY_UNAVAILABLE",
            "IM_IDENTITY_MISMATCH", "IM_PERMISSION_DENIED", "IM_MESSAGE_KEY_CONFLICT", "IM_INVALID_TEXT", "IM_PROVIDER_ATTACHMENT_INVALID");

    private final ImConfigurationRepository channels;
    private final ImProviderStore store;
    private final ImProviderRegistry registry;
    private final ImProviderAdapter.Transport transport;
    private final ImIngressService ingress;
    private final ImApplicationPolicy policy;
    private final ImProviderCommands commands;
    private final ImProviderAttachments attachments;
    private final ImProviderAttachmentInbox attachmentInbox;
    private final Clock clock;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<ImProviderStore.Key, Worker> workers = new ConcurrentHashMap<>();

    ImProviderRuntime(ImConfigurationRepository channels, ImProviderStore store, ImProviderRegistry registry,
            ImProviderAdapter.Transport transport, ImIngressService ingress, ImApplicationPolicy policy,
            ImProviderCommands commands, ImProviderAttachments attachments, ImProviderAttachmentInbox attachmentInbox, Clock clock) {
        this.channels = channels;
        this.store = store;
        this.registry = registry;
        this.transport = transport;
        this.ingress = ingress;
        this.policy = policy;
        this.commands = commands;
        this.attachments = attachments;
        this.attachmentInbox = attachmentInbox;
        this.clock = clock;
    }

    ImProviderAdapter.Callback callback(String publicKey, ImProviderAdapter.Webhook request) {
        var channel = channels.findByPublicKey(publicKey);
        if (!isActive(channel)) { return ImProviderAdapter.Callback.deny(); }
        var key = ImProviderStore.Key.of(channel);
        var connection = store.find(key);
        if (connection == null || connection.mode() != ImProviderAdapter.Mode.WEBHOOK) { return ImProviderAdapter.Callback.deny(); }
        try {
            policy.requireOperationalScope(key.scope());
            var adapter = registry.require(connection.provider());
            var config = store.config(connection);
            var callback = adapter.webhook(config, request);
            if (callback.status() < 300 && callback.status() >= 200) {
                for (var message : callback.messages()) {
                    accept(channel, connection, config, message, null);
                }
                store.observed(key, clock.instant());
            }
            return callback;
        } catch (ImException denied) {
            return unavailable();
        } catch (RuntimeException failure) {
            return unavailable();
        }
    }

    private static ImProviderAdapter.Callback unavailable() {
        return new ImProviderAdapter.Callback(503, "application/json", "{}", java.util.List.of());
    }

    private void accept(ImChannel channel, ImProviderStore.Connection connection, ImProviderAdapter.Config config,
            ImProviderAdapter.Inbound inbound, String lease) {
        if (!allowedGroup(connection.groups(), inbound.groupId())) { return; }
        try {
            ImRules.text(inbound.subject(), 256);
            ImRules.text(inbound.conversation(), 256);
            ImRules.text(inbound.messageId(), 256);
            if (inbound.text() == null || inbound.text().length() > 32000
                    || (inbound.text().isBlank() && inbound.attachments().isEmpty())) { return; }
            // Onboarding verification frames never become Agent input when a provider replays them.
            if (inbound.text().startsWith("/connect ")) { return; }
            JsonNode address = inbound.address();
            if (address == null || !address.isObject() || address.toString().length() > 16384) { return; }
            String conversation = conversationKey(inbound);
            String message = "provider:" + Sha256Digests.framed(conversation, inbound.messageId());
            var key = connection.key();
            ImVerifiedChannelProof proof = (context, current) -> {
                config.requireCurrent();
                ImRules.require(policy.isOperationalScope(key.scope()) && current.equals(channel)
                        && (lease == null || validLease(key, lease)), "IM_PROVIDER_CONNECTION_STALE");
            };
            if (inbound.attachments().isEmpty() && ImProviderCommands.isCommand(inbound.text())) {
                commands.accept(channel, inbound.subject(), conversation, message, ImContent.text(inbound.text()),
                        (context, current) -> {
                            proof.requireCurrent(context, current);
                            ImRules.require(!attachmentInbox.contains(current, message), "IM_MESSAGE_KEY_CONFLICT");
                        }, receipt(key, inbound));
                return;
            }
            if (!attachmentInbox.stage(channel, connection.secretGeneration(), conversation, message, inbound,
                    () -> ingress.providerOrigin(channel, inbound.subject(), proof), clock.instant())) {
                acceptRegular(channel, connection, inbound, conversation, message, (context, current) -> {
                    proof.requireCurrent(context, current);
                    ImRules.require(!attachmentInbox.contains(current, message), "IM_MESSAGE_KEY_CONFLICT");
                    ImRules.require(!attachmentInbox.hasPending(current, conversation), "IM_PROVIDER_ATTACHMENT_ORDER_CHANGED");
                });
            }
        } catch (ImException denied) {
            if (!TERMINAL_DENIALS.contains(denied.code())) { throw denied; }
        }
    }

    private Consumer<ImMessageService.Acceptance> receipt(ImProviderStore.Key key, ImProviderAdapter.Inbound inbound) {
        return accepted -> store.recordAddress(key, accepted.messageId(), inbound.groupId(), inbound.address(), clock.instant());
    }

    private void acceptRegular(ImChannel channel, ImProviderStore.Connection connection, ImProviderAdapter.Inbound inbound,
            String conversation, String message, ImVerifiedChannelProof proof) {
        var route = commands.resolveRegular(channel, conversation, message, proof);
        var receipt = receipt(connection.key(), inbound);
        if (inbound.attachments().isEmpty()) {
            ingress.provider(channel, inbound.subject(), route.conversationKey(), message, inbound.text(), route.proof(), receipt);
        } else {
            var adapter = registry.require(connection.provider());
            var config = store.config(connection);
            ingress.provider(channel, inbound.subject(), route.conversationKey(), message,
                    (context, conversationId) -> attachments.materialize(context, conversationId, message, adapter,
                            config, inbound, transport, () -> {
                                config.requireCurrent();
                                var current = ingress.providerOrigin(channel, inbound.subject(), route.proof());
                                attachmentInbox.requireCurrent(channel, current.context(), current.proof());
                            }),
                    route.proof(), receipt);
        }
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    void clearAttachmentReceipts() {
        var now = clock.instant();
        attachmentInbox.cleanupScopes(now).stream().filter(policy::isActiveScope)
                .forEach(scope -> attachmentInbox.cleanup(scope, now));
    }

    Instant processAttachment(ImProviderAttachmentInbox.Work work, BooleanSupplier executionCurrent) {
        AttachmentResult result = materializeAttachment(work, executionCurrent);
        if (!executionCurrent.getAsBoolean()) { return attachmentInbox.pendingAt(work.key().scope(), work.id()); }
        return attachmentInbox.finish(work, clock.instant(), result.failure(), result.retry());
    }

    private record AttachmentResult(String failure, boolean retry) { }

    private AttachmentResult materializeAttachment(ImProviderAttachmentInbox.Work work, BooleanSupplier executionCurrent) {
        try {
            var key = work.key();
            policy.requireOperationalScope(key.scope());
            var channel = channels.findChannel(key.scope(), key.channelId());
            var connection = store.find(key);
            ImRules.require(isActive(channel) && channel.version() == work.version() && connection != null
                    && connection.secretGeneration() == work.secretGeneration(), "IM_PROVIDER_CONNECTION_STALE");
            var inbound = attachmentInbox.event(work);
            ImRules.require(allowedGroup(connection.groups(), inbound.groupId()), "IM_EXTERNAL_BINDING_DENIED");
            var binding = channels.externalBinding(key.scope(), key.channelId(), inbound.subject());
            ImRules.require(binding != null && binding.id().equals(work.bindingId())
                    && binding.sessionId().equals(work.sessionId()), "IM_EXTERNAL_BINDING_DENIED");
            ImVerifiedChannelProof proof = (context, current) -> {
                policy.requireOperationalScope(key.scope());
                ImRules.require(executionCurrent.getAsBoolean(), "IM_PROVIDER_CONNECTION_STALE");
                var verified = channels.lockBinding(key.scope(), work.bindingId());
                ImRules.require(binding.equals(verified), "IM_EXTERNAL_BINDING_DENIED");
                ImRules.require(channel.equals(current) && attachmentInbox.current(work, clock.instant()),
                        "IM_PROVIDER_CONNECTION_STALE");
            };
            String failure = attachmentInbox.accepted(channel, work.message()) ? null
                    : processAttachmentEvent(work, channel, connection, inbound, proof);
            return new AttachmentResult(failure, false);
        } catch (ImException denied) {
            boolean retry = !TERMINAL_DENIALS.contains(denied.code()) && !"IM_PROVIDER_CONNECTION_STALE".equals(denied.code());
            return new AttachmentResult(denied.code(), retry);
        } catch (RuntimeException failure) {
            return new AttachmentResult("IM_PROVIDER_ATTACHMENT_UNAVAILABLE", true);
        }
    }

    private String processAttachmentEvent(ImProviderAttachmentInbox.Work work, ImChannel channel,
            ImProviderStore.Connection connection, ImProviderAdapter.Inbound inbound, ImVerifiedChannelProof proof) {
        String failure;
        if (attachmentInbox.expired(work, clock.instant()) || (work.containsMedia() && work.attempts() > 5)) {
            failure = "IM_PROVIDER_ATTACHMENT_EXPIRED";
        } else {
            try {
                acceptRegular(channel, connection, inbound, work.route(), work.message(), proof);
                return null;
            } catch (ImException rejected) {
                failure = rejected.code();
                if (!"IM_PROVIDER_ATTACHMENT_INVALID".equals(failure)
                        && !("IM_PROVIDER_ATTACHMENT_UNAVAILABLE".equals(failure) && !attachmentInbox.canRetry(work, clock.instant()))) {
                    throw rejected;
                }
            }
        }
        if (!inbound.attachments().isEmpty() && !Thread.currentThread().isInterrupted()) {
            var route = commands.resolveRegular(channel, work.route(), work.message(), proof);
            ingress.providerAttachmentFailure(channel, inbound.subject(), route.conversationKey(), work.message(), route.proof(),
                    receipt(connection.key(), inbound));
        }
        return failure;
    }

    static boolean allowedGroup(Set<String> groups, String group) {
        return group == null || (!group.isBlank() && groups.contains(group));
    }

    static String conversationKey(ImProviderAdapter.Inbound inbound) {
        return "provider:" + Sha256Digests.framed(inbound.subject(), Objects.toString(inbound.groupId(), ""), inbound.conversation());
    }

    @Scheduled(initialDelay = 4000, fixedDelayString = "${saasforge.im.provider-reconcile-delay-ms:4000}")
    void reconcile() {
        var now = clock.instant();
        workers.forEach((key, worker) -> {
            if (!enabled(key) || !store.renew(key, worker.lease, now, now.plus(LEASE))) { worker.cancel(); }
        });
        int free = LOCAL_CONNECTIONS - workers.size();
        if (free <= 0 || executor.isShutdown()) { return; }
        for (var key : store.available(now, free)) {
            if (workers.containsKey(key) || !enabled(key)) { continue; }
            String lease = UUID.randomUUID().toString();
            if (store.acquire(key, lease, now, now.plus(LEASE))) {
                var worker = new Worker(key, lease);
                workers.put(key, worker);
                worker.future = executor.submit(worker);
            }
        }
    }

    private boolean enabled(ImProviderStore.Key key) {
        return policy.isOperationalScope(key.scope()) && isActive(channels.findChannel(key.scope(), key.channelId()));
    }

    private static boolean isActive(ImChannel channel) {
        return channel != null && channel.type() == ImChannelType.PROVIDER && channel.status() == ImChannelStatus.ACTIVE;
    }

    private boolean validLease(ImProviderStore.Key key, String lease) {
        var state = store.state(key);
        return state != null && lease.equals(state.leaseToken()) && state.leaseUntil().isAfter(clock.instant());
    }

    private final class Worker implements Runnable {
        private final ImProviderStore.Key key;
        private final String lease;
        private volatile Future<?> future;

        private Worker(ImProviderStore.Key key, String lease) {
            this.key = key;
            this.lease = lease;
        }

        void cancel() {
            var task = future;
            if (task != null) { task.cancel(true); }
        }

        @Override public void run() {
            String failure = null;
            try {
                var channel = channels.findChannel(key.scope(), key.channelId());
                var connection = store.find(key);
                if (!isActive(channel) || connection == null || !policy.isOperationalScope(key.scope())) { return; }
                var adapter = registry.require(connection.provider());
                var config = store.config(connection);
                config.requireCurrent();
                store.reserveReceiver(connection, config, lease, clock.instant());
                if (connection.mode() == ImProviderAdapter.Mode.POLLING) {
                    poll(channel, connection, adapter, config);
                } else if (connection.mode() == ImProviderAdapter.Mode.STREAM) {
                    listen(channel, connection, adapter, config);
                    if (active(channel, config)) { failure = "IM_PROVIDER_STREAM_DISCONNECTED"; }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException problem) {
                failure = "IM_PROVIDER_CONNECTION_FAILED";
            } finally {
                workers.remove(key, this);
                // JDBC lease release must still run if the socket task was interrupted.
                boolean interrupted = Thread.interrupted();
                try { store.release(key, lease, clock.instant().plus(failure == null ? Duration.ZERO : RETRY_DELAY), failure); }
                finally { if (interrupted) { Thread.currentThread().interrupt(); } }
            }
        }

        private void poll(ImChannel channel, ImProviderStore.Connection connection, ImProviderAdapter adapter,
                ImProviderAdapter.Config config) throws InterruptedException {
            String cursor = store.state(key).cursor();
            while (active(channel, config)) {
                var batch = adapter.poll(config, cursor, transport);
                if (!active(channel, config)) { return; }
                for (var message : batch.messages()) { ImProviderRuntime.this.accept(channel, connection, config, message, lease); }
                if (batch.cursor() != null && batch.cursor().length() > 16384) {
                    throw new ImException("IM_PROVIDER_CURSOR_INVALID");
                }
                if (!store.checkpoint(key, lease, batch.cursor(), clock.instant())) { return; }
                cursor = batch.cursor();
                if (!batch.messages().isEmpty()) { store.observed(key, clock.instant()); }
                Thread.sleep(Duration.ofMillis(350));
            }
        }

        private void listen(ImChannel channel, ImProviderStore.Connection connection, ImProviderAdapter adapter,
                ImProviderAdapter.Config config) throws InterruptedException {
            adapter.listen(config, transport, new ImProviderAdapter.Receiver() {
                @Override public boolean accept(ImProviderAdapter.Inbound inbound) {
                    try {
                        if (!isActive()) { return false; }
                        ImProviderRuntime.this.accept(channel, connection, config, inbound, lease);
                        store.observed(key, clock.instant());
                        return true;
                    } catch (RuntimeException retry) {
                        return false;
                    }
                }
                @Override public boolean isActive() { return active(channel, config); }
                @Override public String checkpoint() {
                    return isActive() ? store.state(key).cursor() : null;
                }
                @Override public boolean checkpoint(String cursor) {
                    return isActive() && (cursor == null || cursor.length() <= 16384)
                            && store.checkpoint(key, lease, cursor, clock.instant());
                }
            });
        }

        private boolean active(ImChannel startingVersion, ImProviderAdapter.Config config) {
            if (Thread.currentThread().isInterrupted() || !validLease(key, lease)
                    || !policy.isOperationalScope(key.scope())
                    || !startingVersion.equals(channels.findChannel(key.scope(), key.channelId()))) {
                return false;
            }
            try {
                config.requireCurrent();
                return true;
            } catch (ImException stale) {
                return false;
            }
        }
    }

    @Override public void close() {
        workers.values().forEach(Worker::cancel);
        executor.shutdown();
    }
}
