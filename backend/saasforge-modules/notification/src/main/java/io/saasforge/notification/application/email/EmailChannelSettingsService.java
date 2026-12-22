package io.saasforge.notification.application.email;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class EmailChannelSettingsService {

    private static final String ERROR_CODE = "EMAIL_CHANNEL_SETTINGS_INVALID";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([^{}]+)}}");
    private static final Pattern INLINE_IMAGE_CID = Pattern.compile("[A-Za-z0-9._-]{1,80}");
    private static final Set<String> ACCOUNT_VARIABLES = Set.of("senderName", "senderAddress", "providerCode");
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final Logger log = LoggerFactory.getLogger(EmailChannelSettingsService.class);

    private final NotificationRepository repository;
    private final EmailHtmlSanitizer htmlSanitizer;
    private final LongSupplier idSupplier;
    private final Clock clock;

    public EmailChannelSettingsService(
            NotificationRepository repository,
            EmailHtmlSanitizer htmlSanitizer,
            LongSupplier idSupplier,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.htmlSanitizer = Objects.requireNonNull(htmlSanitizer, "htmlSanitizer must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public EmailChannelSettings getOrCreate(
            SecurityContext context,
            String providerCode,
            String senderName,
            String senderAddress
    ) {
        MessageChannelAccount account = findOrCreate(
                Objects.requireNonNull(context, "context must not be null"),
                providerCode,
                senderName,
                senderAddress
        );
        return toSettings(account);
    }

    public EmailChannelSettings update(UpdateEmailChannelSettingsCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = Objects.requireNonNull(command.context(), "context must not be null");
        EmailDefaultSignature signature = sanitizeAndValidate(command.defaultSignature());
        MessageChannelAccount current = findOrCreate(
                context,
                command.providerCode(),
                command.senderName(),
                command.senderAddress()
        );
        MessageChannelAccount updated = withDefaultSignature(
                current,
                command.providerCode(),
                command.senderName(),
                command.senderAddress(),
                signature,
                requireMaintainer(context)
        );
        repository.saveChannelAccount(updated);
        log.info(
                "emailChannelSettingsUpdated tenantId={} accountId={} providerCode={} inlineImageCount={} hasTextSignature={} hasHtmlSignature={} traceId={}",
                context.tenantId(),
                updated.id(),
                updated.providerCode(),
                signature.inlineImages().size(),
                signature.textTemplate() != null,
                signature.htmlTemplate() != null,
                context.traceId()
        );
        return toSettings(updated);
    }

    private MessageChannelAccount findOrCreate(
            SecurityContext context,
            String providerCode,
            String senderName,
            String senderAddress
    ) {
        String normalizedProviderCode = requireText(providerCode, "providerCode must not be blank");
        String normalizedSenderAddress = requireText(senderAddress, "senderAddress must not be blank");
        return repository.findEnabledChannelAccount(
                        context.appId(),
                        context.tenantId(),
                        MessageChannel.EMAIL,
                        normalizedProviderCode
                )
                .orElseGet(() -> {
                    Instant now = Instant.now(clock);
                    MessageChannelAccount account = new MessageChannelAccount(
                            idSupplier.getAsLong(),
                            context.appId(),
                            context.tenantId(),
                            MessageChannel.EMAIL,
                            normalizedProviderCode,
                            normalizedProviderCode,
                            blankToNull(senderName),
                            normalizedSenderAddress,
                            0,
                            MessageChannelAccountStatus.ENABLED,
                            "{}",
                            null,
                            null,
                            null,
                            null,
                            null,
                            now,
                            now,
                            0L, null, null, requireMaintainer(context), requireMaintainer(context)
                    );
                    repository.saveChannelAccount(account);
                    log.info(
                            "emailChannelAccountCreated tenantId={} accountId={} providerCode={} status={} traceId={}",
                            context.tenantId(),
                            account.id(),
                            account.providerCode(),
                            account.status(),
                            context.traceId()
                    );
                    return account;
                });
    }

    private MessageChannelAccount withDefaultSignature(
            MessageChannelAccount current,
            String providerCode,
            String senderName,
            String senderAddress,
            EmailDefaultSignature signature,
            Long actorId
    ) {
        ObjectNode config = readConfig(current.configPayload());
        ObjectNode defaultSignature = config.putObject("defaultSignature");
        putNullable(defaultSignature, "textTemplate", signature.textTemplate());
        putNullable(defaultSignature, "htmlTemplate", signature.htmlTemplate());
        ArrayNode inlineImages = defaultSignature.putArray("inlineImages");
        for (EmailInlineImageRule inlineImage : signature.inlineImages()) {
            ObjectNode node = inlineImages.addObject();
            node.put("cid", inlineImage.cid());
            node.put("fileCode", inlineImage.fileCode());
        }
        Instant now = Instant.now(clock);
        return new MessageChannelAccount(
                current.id(),
                current.appId(),
                current.tenantId(),
                MessageChannel.EMAIL,
                requireText(providerCode, "providerCode must not be blank"),
                current.accountName(),
                blankToNull(senderName),
                requireText(senderAddress, "senderAddress must not be blank"),
                current.priority(),
                MessageChannelAccountStatus.ENABLED,
                writeConfig(config),
                current.secretRef(),
                current.credentialCiphertext(),
                current.credentialKeyVersion(),
                current.dailyQuota(),
                current.monthlyQuota(),
                current.createdAt(),
                now,
                current.versionNo() + 1, null, null, current.createdBy(), actorId
        );
    }

    private EmailChannelSettings toSettings(MessageChannelAccount account) {
        ObjectNode config = readConfig(account.configPayload());
        JsonNode signature = config.get("defaultSignature");
        return new EmailChannelSettings(
                account.id(),
                account.providerCode(),
                account.senderName(),
                account.senderAddress(),
                readDefaultSignature(signature)
        );
    }

    private static EmailDefaultSignature readDefaultSignature(JsonNode node) {
        try { return EmailDefaultSignatureParser.parseNode(node); }
        catch (NotificationException invalid) { throw invalid(invalid.getMessage()); }
    }

    private EmailDefaultSignature sanitizeAndValidate(EmailDefaultSignature signature) {
        EmailDefaultSignature safeSignature = signature == null ? EmailDefaultSignature.empty() : signature;
        String textTemplate = blankToNull(safeSignature.textTemplate());
        String htmlTemplate = blankToNull(safeSignature.htmlTemplate());
        List<EmailInlineImageRule> inlineImages = validateInlineImages(safeSignature.inlineImages());
        validateVariables(textTemplate);
        validateVariables(htmlTemplate);
        String sanitizedHtmlTemplate = htmlTemplate == null ? null : blankToNull(htmlSanitizer.sanitize(htmlTemplate));
        return new EmailDefaultSignature(textTemplate, sanitizedHtmlTemplate, inlineImages);
    }

    private static List<EmailInlineImageRule> validateInlineImages(List<EmailInlineImageRule> inlineImages) {
        if (inlineImages == null || inlineImages.isEmpty()) {
            return List.of();
        }
        Set<String> seenCids = new HashSet<>();
        List<EmailInlineImageRule> safeInlineImages = new ArrayList<>();
        for (EmailInlineImageRule inlineImage : inlineImages) {
            String cid = inlineImage == null ? null : inlineImage.cid();
            String fileCode = inlineImage == null ? null : inlineImage.fileCode();
            if (cid == null || !INLINE_IMAGE_CID.matcher(cid).matches()) {
                throw invalid("email default signature inline image cid is invalid");
            }
            if (!seenCids.add(cid)) {
                throw invalid("email default signature inline image cid is duplicated");
            }
            safeInlineImages.add(new EmailInlineImageRule(
                    cid,
                    requireText(fileCode, "email default signature inline image fileCode must not be blank")
            ));
        }
        return List.copyOf(safeInlineImages);
    }

    private static void validateVariables(String template) {
        if (template == null) {
            return;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        while (matcher.find()) {
            String variableName = matcher.group(1);
            if (!ACCOUNT_VARIABLES.contains(variableName)) {
                throw invalid("email default signature variable is not supported: " + variableName);
            }
        }
    }

    private static ObjectNode readConfig(String configPayload) {
        try {
            JsonNode node = JSON.readTree(configPayload == null || configPayload.isBlank() ? "{}" : configPayload);
            if (node == null || !node.isObject()) {
                throw invalid("email channel account config must be an object");
            }
            return ((ObjectNode) node).deepCopy();
        } catch (JacksonException exception) {
            throw invalid("email channel account config is invalid");
        }
    }

    private static String writeConfig(ObjectNode config) {
        try {
            return JSON.writeValueAsString(config);
        } catch (JacksonException exception) {
            throw invalid("email channel account config is invalid");
        }
    }

    private static void putNullable(ObjectNode node, String fieldName, String value) {
        if (value == null) {
            node.putNull(fieldName);
            return;
        }
        node.put(fieldName, value);
    }

    private static String optionalText(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw invalid("defaultSignature field must be text");
        }
        return blankToNull(node.textValue());
    }

    private static String requiredTextNode(JsonNode node, String message) {
        String value = optionalText(node);
        if (value == null) {
            throw invalid(message);
        }
        return value;
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, ERROR_CODE, message);
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw invalid(message);
        }
        return value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
    private static Long requireMaintainer(SecurityContext context) {
        if (context.authMethod()!=io.saasforge.security.AuthenticationMethod.BEARER
                || context.actor().actorType()!=io.saasforge.security.PrincipalType.SYS_USER || context.actor().actorId()==null) {
            throw new IllegalArgumentException("EMAIL_ACCOUNT_MAINTAINER_REQUIRED");
        }
        return context.actor().actorId();
    }

}
