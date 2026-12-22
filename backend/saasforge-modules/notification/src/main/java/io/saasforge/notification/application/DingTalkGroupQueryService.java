package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

public class DingTalkGroupQueryService {

    private static final Logger log = LoggerFactory.getLogger(DingTalkGroupQueryService.class);
    private static final int MAX_LIMIT = 100;
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    private final NotificationRepository repository;

    public DingTalkGroupQueryService(NotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    public List<DingTalkGroupOption> listEnabled(SecurityContext context, String keyword) {
        Objects.requireNonNull(context, "context must not be null");
        List<DingTalkGroupOption> options = repository.listEnabledChannelAccounts(
                        context.appId(),
                        context.tenantId(),
                        MessageChannel.DINGTALK,
                        keyword,
                        MAX_LIMIT
                )
                .stream()
                .map(DingTalkGroupQueryService::toOption)
                .toList();
        log.info("dingtalkGroupsListed tenantId={} keywordPresent={} returnedCount={} limit={}",
                context.tenantId(), keyword != null && !keyword.isBlank(), options.size(), MAX_LIMIT);
        return options;
    }

    private static DingTalkGroupOption toOption(MessageChannelAccount account) {
        return new DingTalkGroupOption(
                account.id(),
                account.providerCode(),
                account.accountName(),
                robotName(account.configPayload())
        );
    }

    private static String robotName(String configPayload) {
        try {
            JsonNode root = JSON.readTree(configPayload == null || configPayload.isBlank() ? "{}" : configPayload);
            if (root == null || !root.isObject()) {
                return null;
            }
            return optionalText(root.get("robotName"));
        } catch (JacksonException exception) {
            return null;
        }
    }

    private static String optionalText(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }
}
