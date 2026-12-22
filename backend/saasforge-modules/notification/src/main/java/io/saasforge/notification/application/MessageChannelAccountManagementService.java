package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.NotificationHttpAccountPolicy;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotTarget;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

public class MessageChannelAccountManagementService {

    private static final int DEFAULT_PRIORITY = 0;
    private static final Pattern PROVIDER_CODE = Pattern.compile("[A-Za-z0-9._-]{2,60}");
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final Logger log = LoggerFactory.getLogger(MessageChannelAccountManagementService.class);

    private final NotificationHttpAccountPolicy httpPolicy;
    private final NotificationRepository repository;
    private final LongSupplier idSupplier;
    private final Clock clock;
    private final DingTalkRobotCredentialPort dingTalk;

    public MessageChannelAccountManagementService(NotificationRepository repository, LongSupplier idSupplier, Clock clock) {
        this(repository, idSupplier, clock, null, NotificationHttpAccountPolicy.unavailable());
    }

    public MessageChannelAccountManagementService(NotificationRepository repository, LongSupplier idSupplier, Clock clock,
            DingTalkRobotCredentialPort dingTalk, NotificationHttpAccountPolicy httpPolicy) {
        this.httpPolicy = Objects.requireNonNull(httpPolicy);
        this.repository = Objects.requireNonNull(repository);
        this.idSupplier = Objects.requireNonNull(idSupplier);
        this.clock = Objects.requireNonNull(clock);
        this.dingTalk = dingTalk;
    }

    @Transactional(readOnly = true)
    public MessageChannelAccountPage list(ListMessageChannelAccountsQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        SecurityContext context = requireContext(query.context());
        MessageChannel channel = query.channel();
        validateChannelFilter(channel);
        return new MessageChannelAccountPage(
                repository.findChannelAccounts(
                                context.appId(),
                                context.tenantId(),
                                channel,
                                query.keyword(),
                                query.status(),
                                query.pageNo(),
                                query.pageSize()
                        )
                        .stream()
                        .map(account -> toView(context, account))
                        .toList(),
                repository.countChannelAccounts(
                        context.appId(),
                        context.tenantId(),
                        channel,
                        query.keyword(),
                        query.status()
                )
        );
    }

    @Transactional
    public MessageChannelAccountView create(CreateMessageChannelAccountCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        MessageChannel channel = requireManageableChannel(command.channel());
        String providerCode = normalizeProviderCode(command.providerCode());
        ensureProviderCodeAvailable(context, channel, providerCode, null);
        if (channel == MessageChannel.HTTP_CALLBACK) httpPolicy.validate(context, command.httpEndpointProfileId(), command.callbackPath());
        Instant now = clock.instant();
        validateSelection(channel, command.webhookUrl(), command.signingSecret(), command.dingTalkSelection());
        if (channel == MessageChannel.DINGTALK && command.dingTalkSelection() == null) {
            throw credentialInvalid("DingTalk robot endpoint and access-token credential are required");
        }
        MessageChannelAccount account = new MessageChannelAccount(
                idSupplier.getAsLong(),
                context.appId(),
                context.tenantId(),
                channel,
                providerCode,
                requireAccountName(command.accountName()),
                blankToNull(command.senderName()),
                blankToNull(command.senderAddress()),
                normalizePriority(command.priority()),
                MessageChannelAccountStatus.ENABLED,
                createConfigPayload(channel, command.configPayload(), command.robotName(), command.atAll()),
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                0L, command.httpEndpointProfileId(), command.callbackPath(), context.actor().actorId(), context.actor().actorId()
        );
        repository.saveChannelAccount(account);
        if (channel == MessageChannel.DINGTALK) dingTalk.configure(context, account, command.dingTalkSelection());
        log.info(
                "messageChannelAccountCreated tenantId={} accountId={} channel={} providerCode={} status={} credentialConfigured={} priority={} traceId={}",
                context.tenantId(),
                account.id(),
                account.channel(),
                account.providerCode(),
                account.status(),
                credentialConfigured(account),
                account.priority(),
                context.traceId()
        );
        return toView(context, account);
    }

    @Transactional
    public MessageChannelAccountView update(UpdateMessageChannelAccountCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        MessageChannelAccount current = findRequired(context, command.accountId());
        if (current.channel() == MessageChannel.DINGTALK) {
            current = lockDingTalk(context, current.id());
            if (!current.versionNo().equals(command.expectedVersion())) {
                throw new NotificationException(ErrorType.CONFLICT, "MESSAGE_CHANNEL_ACCOUNT_CONFLICT",
                        "message channel account version has changed");
            }
        }
        validateManageableChannel(current.channel());
        MessageChannel channel = command.channel() == null ? current.channel() : requireManageableChannel(command.channel());
        if (current.channel() != channel) {
            throw invalid("message channel account channel cannot be changed");
        }
        String providerCode = normalizeProviderCode(command.providerCode());
        ensureProviderCodeAvailable(context, channel, providerCode, current.id());
        if (channel == MessageChannel.HTTP_CALLBACK) httpPolicy.validate(context, command.httpEndpointProfileId(), command.callbackPath());
        validateSelection(channel, command.webhookUrl(), command.signingSecret(), command.dingTalkSelection());
        MessageChannelAccount updated = new MessageChannelAccount(
                current.id(),
                current.appId(),
                current.tenantId(),
                channel,
                providerCode,
                requireAccountName(command.accountName()),
                blankToNull(command.senderName()),
                blankToNull(command.senderAddress()),
                normalizePriority(command.priority()),
                current.status(),
                updateConfigPayload(
                        channel,
                        command.configPayload(),
                        command.robotName(),
                        command.atAll(),
                        current.configPayload(),
                        current.versionNo()
                ),
                current.secretRef(),
                current.credentialCiphertext(),
                current.credentialKeyVersion(),
                current.dailyQuota(),
                current.monthlyQuota(),
                current.createdAt(),
                clock.instant(),
                current.versionNo() + 1, command.httpEndpointProfileId(), command.callbackPath(), current.createdBy(), context.actor().actorId()
        );
        repository.saveChannelAccount(updated);
        if (command.dingTalkSelection() != null) dingTalk.configure(context, updated, command.dingTalkSelection());
        log.info(
                "messageChannelAccountUpdated tenantId={} accountId={} channel={} providerCode={} status={} credentialConfigured={} priority={} traceId={}",
                context.tenantId(),
                updated.id(),
                updated.channel(),
                updated.providerCode(),
                updated.status(),
                credentialConfigured(updated),
                updated.priority(),
                context.traceId()
        );
        return toView(context, updated);
    }

    @Transactional
    public MessageChannelAccountView enable(ChangeMessageChannelAccountStatusCommand command) {
        return changeStatus(command, MessageChannelAccountStatus.ENABLED);
    }

    @Transactional
    public MessageChannelAccountView disable(ChangeMessageChannelAccountStatusCommand command) {
        return changeStatus(command, MessageChannelAccountStatus.DISABLED);
    }

    private MessageChannelAccountView changeStatus(
            ChangeMessageChannelAccountStatusCommand command,
            MessageChannelAccountStatus status
    ) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        MessageChannelAccount current = findRequired(context, command.accountId());
        if (current.channel() == MessageChannel.DINGTALK) {
            current = lockDingTalk(context, current.id());
            if (status == MessageChannelAccountStatus.ENABLED && (dingTalk == null || !dingTalk.ready(current))) {
                throw credentialInvalid("DingTalk robot credential is unavailable");
            }
        }
        validateManageableChannel(current.channel());
        if (current.channel()==MessageChannel.HTTP_CALLBACK && status==MessageChannelAccountStatus.ENABLED) {
            httpPolicy.validate(context,current.httpEndpointProfileId(),current.callbackPath());
        }
        if (current.status() == status) {
            return toView(context, current);
        }
        MessageChannelAccount updated = new MessageChannelAccount(
                current.id(),
                current.appId(),
                current.tenantId(),
                current.channel(),
                current.providerCode(),
                current.accountName(),
                current.senderName(),
                current.senderAddress(),
                current.priority(),
                status,
                current.configPayload(),
                current.secretRef(),
                current.credentialCiphertext(),
                current.credentialKeyVersion(),
                current.dailyQuota(),
                current.monthlyQuota(),
                current.createdAt(),
                clock.instant(),
                current.versionNo() + 1, current.httpEndpointProfileId(), current.callbackPath(), current.createdBy(), context.actor().actorId()
        );
        repository.saveChannelAccount(updated);
        log.info(
                "messageChannelAccountStatusChanged tenantId={} accountId={} channel={} providerCode={} status={} traceId={}",
                context.tenantId(),
                updated.id(),
                updated.channel(),
                updated.providerCode(),
                updated.status(),
                context.traceId()
        );
        return toView(context, updated);
    }

    private MessageChannelAccount findRequired(SecurityContext context, Long accountId) {
        if (accountId == null) {
            throw notFound("message channel account not found");
        }
        return repository.findChannelAccountById(context.appId(), context.tenantId(), accountId)
                .orElseThrow(() -> notFound("message channel account not found: " + accountId));
    }

    private void ensureProviderCodeAvailable(
            SecurityContext context,
            MessageChannel channel,
            String providerCode,
            Long currentAccountId
    ) {
        if (channel == MessageChannel.HTTP_CALLBACK) return;
        repository.findChannelAccountByProviderCode(context.appId(), context.tenantId(), channel, providerCode)
                .filter(account -> !account.id().equals(currentAccountId))
                .ifPresent(account -> {
                    throw new NotificationException(
                            ErrorType.CONFLICT,
                            "MESSAGE_CHANNEL_ACCOUNT_DUPLICATED",
                            "message channel account providerCode is duplicated"
                    );
                });
    }

    private static MessageChannel requireManageableChannel(MessageChannel channel) {
        if (channel == null) {
            throw invalid("message channel account channel must not be blank");
        }
        validateManageableChannel(channel);
        return channel;
    }

    private static void validateChannelFilter(MessageChannel channel) {
        if (channel != null) {
            validateManageableChannel(channel);
        }
    }

    private static void validateManageableChannel(MessageChannel channel) {
        if (!isExternalChannel(channel)) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "MESSAGE_CHANNEL_ACCOUNT_UNSUPPORTED_CHANNEL",
                    "message channel account channel must be EMAIL, SMS or DINGTALK"
            );
        }
    }

    private static boolean isExternalChannel(MessageChannel channel) {
        return channel == MessageChannel.EMAIL
                || channel == MessageChannel.SMS
                || channel == MessageChannel.DINGTALK
                || channel == MessageChannel.HTTP_CALLBACK;
    }

    private static SecurityContext requireContext(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.authMethod() != io.saasforge.security.AuthenticationMethod.BEARER
                || context.actor().actorType() != io.saasforge.security.PrincipalType.SYS_USER
                || context.actor().actorId() == null) throw invalid("SYS_USER Bearer maintainer required");
        return context;
    }

    private static String normalizeProviderCode(String providerCode) {
        String value = requireText(providerCode, "providerCode must not be blank");
        if (!PROVIDER_CODE.matcher(value).matches()) {
            throw invalid("providerCode can only contain letters, numbers, dot, underscore and hyphen");
        }
        return value;
    }

    private static String requireAccountName(String accountName) {
        String value = requireText(accountName, "accountName must not be blank");
        if (value.length() > 100) {
            throw invalid("accountName must be less than or equal to 100 characters");
        }
        return value;
    }

    private static int normalizePriority(Integer priority) {
        int value = priority == null ? DEFAULT_PRIORITY : priority;
        if (value < 0) {
            throw invalid("priority must be greater than or equal to 0");
        }
        return value;
    }

    private static String createConfigPayload(
            MessageChannel channel,
            String configPayload,
            String robotName,
            Boolean atAll
    ) {
        ObjectNode root = readConfigObject(configPayload);
        if (channel == MessageChannel.DINGTALK) {
            root.remove(DingTalkRobotMentionPolicy.REVISION_KEY);
            applyDingTalkConfig(root, robotName, atAll);
        }
        return writeConfigObject(root);
    }

    private static String updateConfigPayload(
            MessageChannel channel,
            String configPayload,
            String robotName,
            Boolean atAll,
            String currentConfigPayload,
            long currentAccountVersion
    ) {
        String nextConfigPayload = blankToNull(configPayload);
        ObjectNode root = readConfigObject(nextConfigPayload == null ? currentConfigPayload : nextConfigPayload);
        if (channel == MessageChannel.DINGTALK) {
            var previous = DingTalkRobotMentionPolicy.from(currentConfigPayload);
            root.remove(DingTalkRobotMentionPolicy.REVISION_KEY);
            applyDingTalkConfig(root, robotName, atAll);
            long revision = DingTalkRobotMentionPolicy.from(root).atAll() == previous.atAll()
                    ? previous.revision() : Math.addExact(currentAccountVersion, 1);
            if (revision > 0) root.put(DingTalkRobotMentionPolicy.REVISION_KEY, revision);
        }
        return writeConfigObject(root);
    }

    private static ObjectNode readConfigObject(String configPayload) {
        try {
            JsonNode root = JSON.readTree(configPayload == null || configPayload.isBlank() ? "{}" : configPayload);
            if (root == null || !root.isObject()) {
                throw invalid("message channel account config must be a JSON object");
            }
            return ((ObjectNode) root).deepCopy();
        } catch (JacksonException exception) {
            throw invalid("message channel account config is invalid");
        }
    }

    private static String writeConfigObject(ObjectNode root) {
        try {
            return JSON.writeValueAsString(root);
        } catch (JacksonException exception) {
            throw invalid("message channel account config is invalid");
        }
    }

    private static void applyDingTalkConfig(ObjectNode root, String robotName, Boolean atAll) {
        root.remove("messageType");
        if (robotName != null) {
            String safeRobotName = blankToNull(robotName);
            if (safeRobotName == null) {
                root.remove("robotName");
            } else {
                if (safeRobotName.length() > 80) {
                    throw invalid("robotName must be less than or equal to 80 characters");
                }
                root.put("robotName", safeRobotName);
            }
        }
        if (atAll != null) {
            root.put("atAll", atAll);
        }
        rejectSecretFields(root);
    }

    private static void rejectSecretFields(JsonNode node) {
        if (node.isObject()) {
            for (var field : node.properties()) {
                if (DingTalkRobotTarget.secretField(field.getKey())) {
                    throw credentialInvalid("DingTalk robot settings cannot contain credentials");
                }
                rejectSecretFields(field.getValue());
            }
        } else if (node.isArray()) {
            node.forEach(MessageChannelAccountManagementService::rejectSecretFields);
        } else if (node.isTextual() && node.asString().toLowerCase(java.util.Locale.ROOT).contains("access_token=")) {
            throw credentialInvalid("DingTalk robot settings cannot contain credentials");
        }
    }

    private MessageChannelAccount lockDingTalk(SecurityContext context, Long id) {
        return repository.findChannelAccountByIdForUpdate(context.appId(), context.tenantId(), id)
                .orElseThrow(() -> notFound("message channel account not found"));
    }

    private void validateSelection(MessageChannel channel, String webhookUrl, String signingSecret,
            DingTalkRobotCredentialPort.Selection selection) {
        if (hasText(webhookUrl) || hasText(signingSecret) || selection != null && channel != MessageChannel.DINGTALK) {
            throw credentialInvalid("DingTalk robot credentials must be selected from managed credentials");
        }
        if (selection != null && (dingTalk == null || selection.tokenCredentialId() == null)) {
            throw credentialInvalid("DingTalk robot credential is unavailable");
        }
    }

    private MessageChannelAccountView toView(SecurityContext context, MessageChannelAccount account) {
        String configPayload = account.configPayload();
        if (account.channel() == MessageChannel.DINGTALK) {
            try {
                var publicConfig = readConfigObject(configPayload);
                if (publicConfig.remove(DingTalkRobotMentionPolicy.REVISION_KEY) != null) {
                    configPayload = writeConfigObject(publicConfig);
                }
                rejectSecretFields(publicConfig);
            } catch (NotificationException unsafeLegacyConfig) {
                configPayload = "{}";
            }
        }
        DingTalkConfig config = parseDingTalkConfig(configPayload);
        return new MessageChannelAccountView(
                account.id(),
                account.channel(),
                account.providerCode(),
                account.accountName(),
                account.senderName(),
                account.senderAddress(),
                account.priority(),
                account.status(),
                configPayload,
                config.robotName(),
                config.atAll(),
                credentialConfigured(account),
                account.dailyQuota(),
                account.monthlyQuota(),
                account.createdAt(),
                account.updatedAt(),
                account.versionNo(), account.httpEndpointProfileId(), account.callbackPath(),
                account.channel() == MessageChannel.DINGTALK && dingTalk != null ? dingTalk.configuration(context, account) : null
        );
    }

    private boolean credentialConfigured(MessageChannelAccount account) {
        if (account.channel() == MessageChannel.DINGTALK) {
            return dingTalk != null && dingTalk.ready(account);
        }
        return hasText(account.credentialCiphertext())
                || hasText(account.secretRef());
    }

    private static DingTalkConfig parseDingTalkConfig(String configPayload) {
        try {
            JsonNode root = JSON.readTree(configPayload == null || configPayload.isBlank() ? "{}" : configPayload);
            if (root == null || !root.isObject()) {
                return new DingTalkConfig(null, false);
            }
            return new DingTalkConfig(optionalText(root.get("robotName")), Boolean.TRUE.equals(booleanNode(root.get("atAll"))));
        } catch (JacksonException exception) {
            return new DingTalkConfig(null, false);
        }
    }

    private static Boolean booleanNode(JsonNode node) {
        return node != null && node.isBoolean() ? node.booleanValue() : Boolean.FALSE;
    }

    private static String optionalText(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }

    private static String requireText(String value, String message) {
        String normalized = blankToNull(value);
        if (normalized == null) {
            throw invalid(message);
        }
        return normalized;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "MESSAGE_CHANNEL_ACCOUNT_INVALID", message);
    }

    private static NotificationException credentialInvalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "MESSAGE_CHANNEL_ACCOUNT_CREDENTIAL_INVALID", message);
    }

    private static NotificationException notFound(String message) {
        return new NotificationException(ErrorType.NOT_FOUND, "MESSAGE_CHANNEL_ACCOUNT_NOT_FOUND", message);
    }

    private record DingTalkConfig(
            String robotName,
            Boolean atAll
    ) {
    }

}
