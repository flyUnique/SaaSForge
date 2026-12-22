package io.saasforge.notification.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotMessageChannelPort;
import io.saasforge.notification.application.DingTalkRobotMentionPolicy;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpEmailMessageChannelPort;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;
import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedDomesticSmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedGlobalSmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsProperties;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsSender;
import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Reads native configuration and credentials without sending messages or exposing configuration values. */
public final class ConfiguredNotificationProviderBindingCatalog implements NotificationProviderBindingCatalog {
    private final MetadataOwnerAuthorizationPort ownership;
    private static final NativeMetadataOwner GLOBAL = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final NotificationRepository repository;
    private final DingTalkRobotCredentialPort credentials;
    private final Map<MessageChannel, MessageChannelPort> channels = new EnumMap<>(MessageChannel.class);
    private final List<SmsSender> senders;
    private final EmailChannelProperties email;
    private final TencentCloudSmsProperties tencent;
    private final AliyunWrappedSmsProperties aliyun;

    public ConfiguredNotificationProviderBindingCatalog(NotificationRepository repository, DingTalkRobotCredentialPort credentials,
            List<MessageChannelPort> channels, List<SmsSender> senders, EmailChannelProperties email,
            TencentCloudSmsProperties tencent, AliyunWrappedSmsProperties aliyun, MetadataOwnerAuthorizationPort ownership) {
        this.ownership = Objects.requireNonNull(ownership, "ownership");
        this.repository = Objects.requireNonNull(repository);
        this.credentials = credentials;
        channels.forEach(port -> this.channels.putIfAbsent(port.channel(), port));
        this.senders = List.copyOf(senders);
        this.email = email; this.tencent = tencent; this.aliyun = aliyun;
    }

    @Override
    public Optional<Definition> findExact(SecurityContext access, NativeMetadataOwner resourceOwner, MessageChannel channel, NativeMetadataOwner owner, String code, String version) {
        authorize(access, resourceOwner);
        if (channel == MessageChannel.EMAIL || channel == MessageChannel.SMS) {
            if (!ownerAllowed(resourceOwner, owner)) throw new IllegalArgumentException("MESSAGE_PROVIDER_OWNER_DENIED");
        } else {
            requireOwner(resourceOwner, owner);
        }
        if (channel == MessageChannel.DINGTALK) {
            if (owner.equals(GLOBAL)) return dingTalkRuntime().filter(d -> d.code().equals(code) && d.version().equals(version));
            if (!resourceOwner.scope().equals(MetadataScope.TENANT) || !owner.equals(resourceOwner)) return Optional.empty();
            return repository.findChannelAccountByProviderCode(access.appId(), resourceOwner.tenantId(), channel, code)
                    .flatMap(account -> accountDefinition(access, resourceOwner, account, version, false));
        }
        return configured(channel, access.appId()).stream().filter(d -> d.owner().equals(owner) && d.code().equals(code)
                && d.version().equals(version)).findFirst();
    }

    @Override
    public Optional<DingTalkGroupDefinition> findCurrentDingTalkGroup(SecurityContext access, NativeMetadataOwner owner, String code) {
        authorize(access, owner);
        if (owner.scope() != MetadataScope.TENANT || !owner.appId().equals(access.appId())) return Optional.empty();
        return repository.findEnabledChannelAccount(owner.appId(), owner.tenantId(), MessageChannel.DINGTALK, code)
                .filter(account -> account.providerCode().equals(code))
                .flatMap(account -> accountDefinition(access, owner, account, null, true)
                        .map(definition -> new DingTalkGroupDefinition(definition, account.accountName())));
    }

    @Override
    public CandidatePage candidates(SecurityContext access, NativeMetadataOwner resourceOwner, MessageChannel channel, int offset, int limit, String search) {
        authorize(access, resourceOwner);
        if (offset < 0 || limit < 1 || limit > 100 || search == null || search.length() > 256 || !search.equals(search.trim()))
            throw new IllegalArgumentException("MESSAGE_PROVIDER_PAGE_INVALID");
        if (channel == MessageChannel.DINGTALK) return dingTalkCandidates(access, resourceOwner, offset, limit, search);
        var available = configured(channel, access.appId()).stream().filter(d -> ownerAllowed(resourceOwner, d.owner()))
                .filter(d -> search.isEmpty() || d.code().contains(search))
                .sorted(Comparator.comparing(Definition::code)).toList();
        int from = Math.min(offset, available.size());
        int to = (int) Math.min((long) offset + limit, available.size());
        return new CandidatePage(available.subList(from, to), to < available.size() ? to : null);
    }

    private List<Definition> configured(MessageChannel channel, Long appId) {
        MessageChannelPort selected = channels.get(channel);
        if (channel == MessageChannel.INBOX && selected instanceof LocalMessageChannelPort)
            return List.of(definition(channel, selected.providerCode(), fields("INBOX", "1"),
                    Set.of(MessageContentFormat.PLAIN_TEXT, MessageContentFormat.MARKDOWN), Set.of()));
        if (channel == MessageChannel.EMAIL && selected instanceof SmtpEmailMessageChannelPort smtp
                && email != null && email.isEnabled() && smtp.isCredentialReady()) {
            email.validate();
            var connection = email.isAuthEnabled() ? SmtpConnection.from(email) : null;
            var owner = connection == null ? GLOBAL : new NativeMetadataOwner(connection.owner().scope(), connection.owner().appId(), null);
            var version = connection == null ? "1" : Long.toString(connection.revision());
            var formats = email.isHtmlEnabled() ? Set.of(MessageContentFormat.values())
                    : Set.of(MessageContentFormat.PLAIN_TEXT, MessageContentFormat.MARKDOWN);
            return List.of(new Definition(owner, channel, email.getProviderCode(), version, fields(email.getProviderCode(), email.getHost(), email.getPort(),
                    connection == null ? null : connection.id(), email.getFromAddress(), email.getFromName(), email.getRecipientAddress(), mapDigest(email.getRecipientAddresses()),
                    email.isSslEnabled(), email.isStartTlsEnabled(), email.isAuthEnabled(), email.isHtmlEnabled(), email.getMaxAttachmentCount(),
                    email.getMaxAttachmentTotalBytes(), fields(email.getAllowedAttachmentContentTypes().stream().sorted().toArray()),
                    email.getConnectionTimeout(), email.getReadTimeout(), email.getWriteTimeout()), formats, Set.of()));
        }
        if (channel != MessageChannel.SMS || !(selected instanceof RoutingSmsMessageChannelPort)) return List.of();
        List<Definition> result = new ArrayList<>();
        senders.stream().filter(TencentCloudSmsSender.class::isInstance).map(TencentCloudSmsSender.class::cast)
                .filter(sender -> TencentCloudSmsMessageChannelPort.PROVIDER_ROUTE.equals(sender.providerRoute()))
                .findFirst().flatMap(sender -> tencentSmsDefinition(sender, appId)).ifPresent(result::add);
        if (aliyun != null && aliyun.isEnabled()) {
            aliyun.validate();
            if (senders.stream().anyMatch(s -> s instanceof AliyunWrappedDomesticSmsSender domestic && domestic.isCredentialReady())) {
                result.add(wrappedSmsDefinition(aliyun.route(false),
                        fields(aliyun.getProviderCode(), aliyun.getEndpoint(), aliyun.getApiCode(), aliyun.getRequestTimeout()),
                        Set.of(SmsProviderSendMode.TEMPLATE_CODE, SmsProviderSendMode.DIRECT_CONTENT)));
            }
            if (aliyun.isGlobalEnabled() && senders.stream().anyMatch(s -> s instanceof AliyunWrappedGlobalSmsSender global && global.isCredentialReady())) {
                result.add(wrappedSmsDefinition(aliyun.route(true),
                        fields(aliyun.getGlobalProviderCode(), aliyun.getGlobalEndpoint(), aliyun.getGlobalApiCode(), aliyun.getGlobalFrom(),
                                aliyun.getGlobalSmsType(), aliyun.getGlobalRegion(), aliyun.getGlobalEndpointOverride(),
                                aliyun.getGlobalValidityPeriod(), aliyun.getGlobalChannelId(), aliyun.getRequestTimeout()),
                        Set.of(SmsProviderSendMode.DIRECT_CONTENT)));
            }
        }
        return List.copyOf(result);
    }

    private CandidatePage accountCandidates(SecurityContext access, NativeMetadataOwner resourceOwner, int offset, int limit, String search) {
        if (!resourceOwner.scope().equals(MetadataScope.TENANT)) return new CandidatePage(List.of(), null);
        if (!(channels.get(MessageChannel.DINGTALK) instanceof DingTalkRobotMessageChannelPort) || credentials == null)
            return new CandidatePage(List.of(), null);
        // Adapt the native bounded page contract; read at most two pages for an arbitrary offset.
        int firstPage = offset / 100 + 1;
        List<MessageChannelAccount> raw = new ArrayList<>(repository.findChannelAccounts(access.appId(), resourceOwner.tenantId(),
                MessageChannel.DINGTALK, search, MessageChannelAccountStatus.ENABLED, firstPage, 100));
        int withinPage = offset % 100;
        if (withinPage + limit > 100 && firstPage < Integer.MAX_VALUE)
            raw.addAll(repository.findChannelAccounts(access.appId(), resourceOwner.tenantId(), MessageChannel.DINGTALK, search,
                    MessageChannelAccountStatus.ENABLED, firstPage + 1, 100));
        int from = Math.min(withinPage, raw.size());
        int to = Math.min(withinPage + limit, raw.size());
        var items = raw.subList(from, to).stream().map(a -> accountDefinition(access, resourceOwner, a, null, false)).flatMap(Optional::stream).toList();
        long total = repository.countChannelAccounts(access.appId(), resourceOwner.tenantId(), MessageChannel.DINGTALK, search, MessageChannelAccountStatus.ENABLED);
        long next = (long) offset + (to - from);
        return new CandidatePage(items, next < total && next > offset && next <= Integer.MAX_VALUE ? (int) next : null);
    }

    private Optional<Definition> dingTalkRuntime() {
        MessageChannelPort selected = channels.get(MessageChannel.DINGTALK);
        if (!(selected instanceof DingTalkRobotMessageChannelPort) || credentials == null) return Optional.empty();
        // This describes the registered routing protocol. Each delivery still authorizes its own native group account.
        return Optional.of(new Definition(GLOBAL, MessageChannel.DINGTALK, selected.providerCode(), "runtime:1",
                fields("DINGTALK_RUNTIME_GROUP", "1", selected.providerCode(), "NATIVE_RECIPIENT_GROUP_ACCOUNT"),
                Set.of(MessageContentFormat.PLAIN_TEXT, MessageContentFormat.MARKDOWN), Set.of()));
    }

    private CandidatePage dingTalkCandidates(SecurityContext access, NativeMetadataOwner resourceOwner, int offset, int limit, String search) {
        var runtime = dingTalkRuntime().filter(d -> search.isEmpty() || d.code().contains(search)).stream().toList();
        int prefix = runtime.size();
        var items = new ArrayList<Definition>();
        if (offset < prefix) items.addAll(runtime.subList(offset, prefix));
        if (!resourceOwner.scope().equals(MetadataScope.TENANT)) return new CandidatePage(items, null);
        int remaining = limit - items.size();
        if (remaining == 0) {
            long total = repository.countChannelAccounts(access.appId(), resourceOwner.tenantId(), MessageChannel.DINGTALK, search, MessageChannelAccountStatus.ENABLED);
            return new CandidatePage(items, total > 0 ? prefix : null);
        }
        var accounts = accountCandidates(access, resourceOwner, Math.max(0, offset - prefix), remaining, search);
        items.addAll(accounts.items());
        Integer next = accounts.nextOffset();
        return new CandidatePage(items, next != null && (long) next + prefix <= Integer.MAX_VALUE ? next + prefix : null);
    }

    private Optional<Definition> accountDefinition(SecurityContext access, NativeMetadataOwner resourceOwner,
            MessageChannelAccount account, String requestedVersion, boolean ruleBinding) {
        if (!(channels.get(MessageChannel.DINGTALK) instanceof DingTalkRobotMessageChannelPort) || credentials == null
                || !account.appId().equals(access.appId()) || !account.tenantId().equals(resourceOwner.tenantId())
                || account.channel() != MessageChannel.DINGTALK || account.status() != MessageChannelAccountStatus.ENABLED) return Optional.empty();
        var policy = credentials.readyPolicy(account);
        if (policy == null) return Optional.empty();
        var mention = DingTalkRobotMentionPolicy.from(account.configPayload());
        String version = account.id() + ":managed:" + policy.revision();
        String digest = fields(account.id(), policy.revision(), account.providerCode(), mention.atAll(), mention.revision());
        if (mention.revision() > 0) version += ":mentions:" + mention.revision();
        String legacyVersion = policy.revision() == 1 && mention.revision() == 0 ? policy.legacyVersion() : null;
        // A persisted rule binding resolves by business key and carries the exact predecessor evidence.
        if (legacyVersion != null && (ruleBinding || legacyVersion.equals(requestedVersion))) {
            version = legacyVersion;
            digest = policy.legacyDigest();
        } else if (requestedVersion != null && !requestedVersion.equals(version)) {
            return Optional.empty();
        }
        return Optional.of(new Definition(resourceOwner, MessageChannel.DINGTALK, account.providerCode(),
                version, digest, Set.of(MessageContentFormat.PLAIN_TEXT, MessageContentFormat.MARKDOWN), Set.of()));
    }
    private Optional<Definition> tencentSmsDefinition(TencentCloudSmsSender sender, Long appId) {
        String route = TencentCloudSmsMessageChannelPort.PROVIDER_ROUTE;
        var formats = Set.of(MessageContentFormat.PLAIN_TEXT);
        var modes = Set.of(SmsProviderSendMode.TEMPLATE_CODE);
        var nativePolicy = sender.readyPolicy(appId);
        if (nativePolicy.isPresent()) {
            var policy = nativePolicy.get();
            return Optional.of(new Definition(GLOBAL, MessageChannel.SMS, route,
                    policy.version(), policy.configurationDigest(), formats, modes));
        }
        if (!sender.legacyAvailable() || tencent == null || !tencent.isEnabled()) return Optional.empty();
        tencent.validate();
        return Optional.of(definition(MessageChannel.SMS, route,
                fields(tencent.getProviderCode(), tencent.getSdkAppId(), tencent.getSign(), tencent.getSenderId(),
                        mapDigest(tencent.getRecipientPhoneNumbers())), formats, modes));
    }

    private static Definition wrappedSmsDefinition(AliyunWrappedSmsRoute route, String revisionDigest, Set<SmsProviderSendMode> modes) {
        var owner = new NativeMetadataOwner(route.owner().scope(), route.owner().appId(), null);
        return new Definition(owner, MessageChannel.SMS, route.route(), Long.toString(route.revision()), revisionDigest,
                Set.of(MessageContentFormat.PLAIN_TEXT), modes);
    }

    private static Definition definition(MessageChannel channel, String code, String revision, Set<MessageContentFormat> formats, Set<SmsProviderSendMode> modes) {
        return new Definition(GLOBAL, channel, code, "1", revision, formats, modes);
    }
    public static String legacyDingTalkRevisionDigest(Long accountId, Long version, String config, String secretRef,
            String keyVersion, String senderName, String senderAddress, Integer priority, Integer dailyQuota, Integer monthlyQuota) {
        return fields(accountId, version, config, secretRef, keyVersion, senderName, senderAddress, priority, dailyQuota, monthlyQuota);
    }

    private static String fields(Object... values) {
        return Sha256Digests.framed(Arrays.stream(values).map(v -> v == null ? "NULL" : v.getClass().getName() + ":" + v).toArray(String[]::new));
    }
    private static String mapDigest(Map<String, String> values) {
        if (values == null) return fields((Object) null);
        List<Object> facts = new ArrayList<>();
        values.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> { facts.add(e.getKey()); facts.add(e.getValue()); });
        return fields(facts.toArray());
    }
    private static void requireOwner(NativeMetadataOwner resourceOwner, NativeMetadataOwner providerOwner) {
        if (!GLOBAL.equals(providerOwner) && !resourceOwner.equals(providerOwner)) throw new IllegalArgumentException("MESSAGE_PROVIDER_OWNER_DENIED");
    }
    private static boolean ownerAllowed(NativeMetadataOwner resourceOwner, NativeMetadataOwner providerOwner) {
        return GLOBAL.equals(providerOwner) || resourceOwner.equals(providerOwner)
                || providerOwner.scope() == MetadataScope.APP && providerOwner.appId().equals(resourceOwner.appId());
    }
    private void authorize(SecurityContext access, NativeMetadataOwner resourceOwner) {
        if (resourceOwner.appId() != null && !access.appId().equals(resourceOwner.appId()))
            throw new IllegalArgumentException("MESSAGE_PROVIDER_OWNER_DENIED");
        ownership.requireAllowed(access, resourceOwner, "notification:message:read");
        if (access.actor().actorType() != PrincipalType.SYS_USER || !access.hasPermission("notification:message:read"))
            throw new IllegalArgumentException("MESSAGE_PROVIDER_DENIED");
    }
}
