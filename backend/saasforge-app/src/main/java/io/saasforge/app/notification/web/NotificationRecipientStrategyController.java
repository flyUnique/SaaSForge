package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyExample;
import io.saasforge.notification.application.recipient.RecipientStrategyTriggerReference;
import io.saasforge.notification.application.recipient.iam.IamAudienceConfig;
import io.saasforge.notification.application.recipient.iam.IamAudienceConfigParser;
import io.saasforge.notification.application.recipient.iam.IamAudienceRecipientStrategyResolver;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.NotificationAudienceResolveCommand;
import io.saasforge.notification.port.NotificationAudienceResolvedUser;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/notifications/recipient-strategies")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationRecipientStrategyController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";
    private static final String MANAGE_PERMISSION_CODE = "notification:message:manage";
    private static final int MAX_SAMPLE_SIZE = 10;

    private final MessageRecipientStrategyCatalog catalog;
    private final ObjectProvider<NotificationAudienceResolverPort> audienceResolverPortProvider;
    private final IamAudienceConfigParser iamAudienceConfigParser = new IamAudienceConfigParser();

    public NotificationRecipientStrategyController(
            MessageRecipientStrategyCatalog catalog,
            ObjectProvider<NotificationAudienceResolverPort> audienceResolverPortProvider
    ) {
        this.catalog = catalog;
        this.audienceResolverPortProvider = audienceResolverPortProvider;
    }

    @GetMapping
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<RecipientStrategyResponse>> list(
            @RequestParam(required = false) String sourceModule,
            @RequestParam(required = false) MessageChannel channel,
            @RequestParam(required = false) String keyword
    ) {
        String normalizedModule = normalizeFilter(sourceModule);
        String normalizedKeyword = normalizeFilter(keyword);
        List<RecipientStrategyResponse> responses = catalog.definitions().stream()
                .filter(definition -> normalizedModule == null || definition.sourceModule().equals(normalizedModule))
                .filter(definition -> channel == null || definition.supportedChannels().contains(channel))
                .filter(definition -> matchesKeyword(definition, normalizedKeyword))
                .map(RecipientStrategyResponse::from)
                .sorted(Comparator.comparing(RecipientStrategyResponse::sourceModule)
                        .thenComparing(RecipientStrategyResponse::strategyType))
                .toList();
        return WebResponse.success(responses);
    }

    @PostMapping("/estimate")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<RecipientStrategyEstimateResponse> estimate(@RequestBody RecipientStrategyEstimateRequest request) {
        if (!IamAudienceRecipientStrategyResolver.STRATEGY_TYPE.equals(request.strategyType())) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_RECIPIENT_STRATEGY_ESTIMATE_UNSUPPORTED",
                    "recipient strategy estimate only supports IAM_AUDIENCE"
            );
        }
        NotificationAudienceResolverPort audienceResolverPort = audienceResolverPortProvider.getIfAvailable();
        if (audienceResolverPort == null) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_AUDIENCE_RESOLVER_UNAVAILABLE",
                    "notification audience resolver is unavailable"
            );
        }
        SecurityContext context = SecurityContextHolder.requireContext();
        IamAudienceConfig config = iamAudienceConfigParser.parse(request.configPayload());
        List<NotificationAudienceResolvedUser> users = audienceResolverPort.estimate(new NotificationAudienceResolveCommand(
                context,
                config.audienceMode().name(),
                config.userIds(),
                config.roleIds(),
                config.orgIds(),
                config.includeChildOrgs(),
                config.onlyActiveUsers()
        ));
        List<RecipientStrategyEstimateSample> samples = users.stream()
                .limit(MAX_SAMPLE_SIZE)
                .map(RecipientStrategyEstimateSample::from)
                .toList();
        return WebResponse.success(new RecipientStrategyEstimateResponse(
                request.strategyType(),
                users.size(),
                samples,
                users.size() > samples.size()
        ));
    }

    private static boolean matchesKeyword(MessageRecipientStrategyDefinition definition, String keyword) {
        if (keyword == null) {
            return true;
        }
        String normalizedKeyword = keyword.toLowerCase(Locale.ROOT);
        return containsIgnoreCase(definition.strategyType(), normalizedKeyword)
                || containsIgnoreCase(definition.displayName(), normalizedKeyword)
                || containsIgnoreCase(definition.description(), normalizedKeyword)
                || containsIgnoreCase(definition.sourceModule(), normalizedKeyword);
    }

    private static boolean containsIgnoreCase(String value, String normalizedKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(normalizedKeyword);
    }

    private static String normalizeFilter(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public record RecipientStrategyResponse(
            String strategyType,
            String displayName,
            String description,
            String sourceModule,
            List<MessageChannel> supportedChannels,
            List<MessageChannel> defaultChannels,
            java.util.Map<String, Object> configSchema,
            boolean requiresBizReference,
            java.util.Map<String, Object> defaultConfigPayload,
            java.util.Map<String, Object> configUiSchema,
            List<RecipientStrategyTriggerReference> applicableTriggers,
            List<RecipientStrategyExample> examples,
            List<String> warnings
    ) {
        private static RecipientStrategyResponse from(MessageRecipientStrategyDefinition definition) {
            return new RecipientStrategyResponse(
                    definition.strategyType(),
                    definition.displayName(),
                    definition.description(),
                    definition.sourceModule(),
                    definition.supportedChannels(),
                    definition.defaultChannels(),
                    definition.configSchema(),
                    definition.requiresBizReference(),
                    definition.defaultConfigPayload(),
                    definition.configUiSchema(),
                    definition.applicableTriggers(),
                    definition.examples(),
                    definition.warnings()
            );
        }
    }

    public record RecipientStrategyEstimateRequest(
            String strategyType,
            Map<String, Object> configPayload
    ) {
        public RecipientStrategyEstimateRequest {
            configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
        }
    }

    public record RecipientStrategyEstimateResponse(
            String strategyType,
            int totalCount,
            List<RecipientStrategyEstimateSample> samples,
            boolean truncated
    ) {
        public RecipientStrategyEstimateResponse {
            samples = samples == null ? List.of() : List.copyOf(samples);
        }
    }

    public record RecipientStrategyEstimateSample(
            String displayNameMasked,
            String primaryOrgName
    ) {
        private static RecipientStrategyEstimateSample from(NotificationAudienceResolvedUser user) {
            return new RecipientStrategyEstimateSample(
                    maskDisplayName(firstNonBlank(user.displayName(), user.username(), "用户")),
                    user.primaryOrgName()
            );
        }
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String maskDisplayName(String value) {
        String normalized = value == null || value.isBlank() ? "用户" : value.trim();
        if (normalized.length() <= 1) {
            return "*";
        }
        if (normalized.length() == 2) {
            return normalized.charAt(0) + "*";
        }
        return normalized.charAt(0) + "*" + normalized.charAt(normalized.length() - 1);
    }
}
