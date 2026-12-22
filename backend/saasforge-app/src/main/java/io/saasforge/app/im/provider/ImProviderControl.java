package io.saasforge.app.im.provider;

import io.saasforge.app.im.provider.device.DingTalkCardProtocol;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImRequestCodec;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.im.application.ImConfigurationService;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ImProviderControl {
    private final ImApplicationPolicy policy;
    private final ImUiQueries queries;
    private final ImConfigurationService configuration;
    private final ImConfigurationRepository channels;
    private final ImProviderStore store;
    private final ImProviderRegistry registry;
    private final ImProviderCredentials credentials;
    private final Clock clock;

    ImProviderControl(ImApplicationPolicy policy, ImUiQueries queries, ImConfigurationService configuration,
            ImConfigurationRepository channels, ImProviderStore store, ImProviderRegistry registry, ImProviderCredentials credentials, Clock clock) {
        this.policy = policy;
        this.queries = queries;
        this.configuration = configuration;
        this.channels = channels;
        this.store = store;
        this.registry = registry;
        this.credentials = credentials;
        this.clock = clock;
    }

    record Create(String provider, ImProviderAdapter.Mode mode, String accountId, String definitionId, String alias,
                  Map<String, String> settings, Map<String, String> credentialIds, Set<String> allowedGroups) {
        @Override public String toString() { return "ImProviderCreate[provider=" + provider + ", mode=" + mode + "]"; }
    }

    record Update(String version, Map<String, String> settings, Map<String, String> credentialIds, Set<String> allowedGroups) {
        @Override public String toString() { return "ImProviderUpdate[REDACTED]"; }
    }

    record View(Long id, String publicKey, String provider, ImProviderAdapter.Mode mode, String accountId,
                ImChannelStatus status, Long definitionId, String alias, String version, Set<String> allowedGroups,
                String runtime, Instant lastEventAt, Map<String, String> settings, Map<String, String> credentialIds) { }

    List<ImProviderRegistry.ProviderView> catalog(SecurityContext context) {
        policy.requireConfigurationManager(context);
        return registry.catalog();
    }

    List<View> channels(SecurityContext context, long after, int limit) {
        policy.requireConfigurationManager(context);
        var scope = ImActor.from(context).scope();
        return store.list(scope, after, ImRules.limit(limit)).stream().map(key ->
                view(context, channels.findChannel(scope, key.channelId()), store.find(key), store.state(key))).toList();
    }

    View create(SecurityContext context, Create command) {
        policy.requireConfigurationManager(context);
        var adapter = registry.require(command.provider());
        var config = validate(adapter, command);
        Long definition = ImRequestCodec.id(command.definitionId());
        queries.requireRoute(context, definition, command.alias());
        try {
            return configuration.create(context, new ImConfigurationService.CreateChannel(
                    ImChannelType.PROVIDER, definition, command.alias(), null, false, null), channel -> {
                store.insert(channel, adapter.id(), config, command.allowedGroups());
                var key = ImProviderStore.Key.of(channel);
                var connection = store.find(key);
                command.credentialIds().forEach((field, value) -> credentials.bind(context, connection, field, ImRequestCodec.id(value)));
                return view(context, channel, connection, store.state(key));
            });
        } catch (DuplicateKeyException duplicate) {
            throw new ImException("IM_PROVIDER_ACCOUNT_IN_USE");
        }
    }

    View update(SecurityContext context, Long id, Update request) {
        policy.requireConfigurationManager(context);
        var scope = ImActor.from(context).scope();
        var key = new ImProviderStore.Key(scope, id);
        var channel = channels.findChannel(scope, id);
        ImRules.require(channel != null && channel.type() == ImChannelType.PROVIDER, "IM_PROVIDER_CHANNEL_DENIED");
        ImRules.require(request.credentialIds() != null, "IM_PROVIDER_CONFIGURATION_INVALID");
        try {
            return configuration.setStatus(context, id, channel.status(), ImRequestCodec.cursor(request.version()), current -> {
                var previous = store.find(key);
                ImRules.require(previous != null, "IM_PROVIDER_CHANNEL_DENIED");
                ImRules.require(!previous.legacyCredentials(), "IM_PROVIDER_CREDENTIAL_UPGRADE_REQUIRED");
                var existing = credentials.selections(previous);
                var merged = new LinkedHashMap<String, String>();
                existing.forEach((field, binding) -> merged.put(field, binding.credentialId().toString()));
                merged.putAll(request.credentialIds());
                if ("mattermost".equals(previous.provider()) && request.settings() != null
                        && !java.util.Objects.equals(previous.settings().get("serverUrl"), request.settings().get("serverUrl"))) {
                    ImRules.require(request.credentialIds().keySet().containsAll(Set.of("botToken", "webhookToken")),
                            "IM_PROVIDER_HOST_CHANGE_REQUIRES_CREDENTIALS");
                }
                var requested = new Create(previous.provider(), previous.mode(), previous.accountId(), current.definitionId().toString(),
                        current.alias(), request.settings(), merged, request.allowedGroups());
                var checked = validate(registry.require(previous.provider()), requested);
                var changes = changedCredentials(previous, request.settings(), existing, merged);
                changes.keySet().forEach(field -> {
                    var binding = existing.get(field);
                    if (binding != null) { credentials.unbind(context, binding); }
                });
                store.update(current, previous.provider(), checked, request.allowedGroups(), previous.secretGeneration());
                var next = store.find(key);
                changes.forEach((field, credentialId) -> credentials.bind(context, next, field, credentialId));
                return view(context, current, next, store.state(key));
            });
        } catch (DuplicateKeyException duplicate) {
            throw new ImException("IM_PROVIDER_ACCOUNT_IN_USE");
        }
    }

    View createFromEnrollment(SecurityContext context, String provider, ImProviderAdapter.Mode mode,
            String accountId, Long definitionId, String alias, Map<String, String> settings, Map<String, String> materials) {
        var references = credentials.storeEnrollment(context, provider, materials);
        return create(context, new Create(provider, mode, accountId, definitionId.toString(), alias, settings,
                references, Set.of()));
    }

    private static Map<String, Long> changedCredentials(ImProviderStore.Connection previous, Map<String, String> settings,
            Map<String, CredentialBinding> existing, Map<String, String> selected) {
        var changes = new LinkedHashMap<String, Long>();
        selected.forEach((field, reference) -> {
            var binding = existing.get(field);
            var id = ImRequestCodec.id(reference);
            var policy = ImProviderCredentialPolicy.policy(previous.provider(), previous.mode().name(),
                    previous.accountId(), settings, field);
            if (binding == null || !binding.credentialId().equals(id) || !binding.consumerPolicy().equals(policy)) {
                changes.put(field, id);
            }
        });
        return changes;
    }

    View channel(SecurityContext context, Long id) {
        policy.requireConfigurationManager(context);
        var scope = ImActor.from(context).scope();
        var key = new ImProviderStore.Key(scope, id);
        var connection = store.find(key);
        ImRules.require(connection != null, "IM_PROVIDER_CHANNEL_DENIED");
        return view(context, channels.findChannel(scope, id), connection, store.state(key));
    }

    static ImProviderAdapter.Config validate(ImProviderAdapter adapter, Create command) {
        ImRules.require(command.mode() != null && adapter.modes().contains(command.mode()) && command.settings() != null && command.credentialIds() != null
                && command.allowedGroups() != null && command.allowedGroups().size() <= 100, "IM_PROVIDER_CONFIGURATION_INVALID");
        ImRules.text(command.accountId(), 256);
        command.allowedGroups().forEach(group -> ImRules.text(group, 256));
        var fields = adapter.fields(command.mode());
        validateFields(command.settings(), fields.stream().filter(field -> !field.secret()).toList());
        validateFields(command.credentialIds(), fields.stream().filter(ImProviderAdapter.Field::secret).toList());
        command.credentialIds().values().forEach(ImRequestCodec::id);
        if ("dingtalk".equals(adapter.id()) && command.settings().containsKey(DingTalkCardProtocol.TEMPLATE_FIELD)) {
            ImRules.require(DingTalkCardProtocol.validTemplate(command.settings().get(DingTalkCardProtocol.TEMPLATE_FIELD)),
                    "IM_PROVIDER_CONFIGURATION_INVALID");
        }
        if ("yunzhijia".equals(adapter.id())) {
            String chatId = command.settings().get("chat_id");
            ImRules.require(chatId != null && command.allowedGroups().equals(Set.of(chatId)), "IM_PROVIDER_GROUPS_INVALID");
        }
        if ("mattermost".equals(adapter.id())) {
            ImRules.require(!command.allowedGroups().isEmpty(), "IM_PROVIDER_GROUPS_INVALID");
        }
        return new ImProviderAdapter.Config(command.accountId(), command.mode(), command.settings(), Map.of());
    }

    private static void validateFields(Map<String, String> values, List<ImProviderAdapter.Field> fields) {
        ImRules.require(values.keySet().stream().allMatch(name -> fields.stream().anyMatch(field -> field.key().equals(name))),
                "IM_PROVIDER_CONFIGURATION_INVALID");
        fields.forEach(field -> {
            String value = values.get(field.key());
            if (field.required() || values.containsKey(field.key())) { ImRules.text(value, 4096); }
        });
    }

    private View view(SecurityContext context, ImChannel channel, ImProviderStore.Connection connection, ImProviderStore.State state) {
        Instant now = clock.instant();
        String runtime;
        if (channel.status() == ImChannelStatus.DISABLED) { runtime = "DISABLED"; }
        else if (state.failureCode() != null && (state.leaseToken() == null || now.isAfter(state.leaseUntil()))) { runtime = "RETRYING"; }
        else if (connection.mode() == ImProviderAdapter.Mode.WEBHOOK) {
            runtime = state.lastEventAt() == null ? "WAITING_CALLBACK" : "LAST_CALLBACK_RECEIVED";
        } else {
            runtime = state.leaseToken() != null && now.isBefore(state.leaseUntil()) ? "RUNNING" : "WAITING_CONNECTION";
        }
        return new View(channel.id(), channel.publicKey(), connection.provider(), connection.mode(), connection.accountId(),
                channel.status(), channel.definitionId(), channel.alias(), Long.toString(channel.version()), connection.groups(),
                runtime, state.lastEventAt(), connection.settings(), credentials.visibleSelections(context, connection));
    }
}
