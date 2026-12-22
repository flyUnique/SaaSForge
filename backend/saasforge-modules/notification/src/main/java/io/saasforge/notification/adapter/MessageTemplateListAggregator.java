package io.saasforge.notification.adapter;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Aggregates template rows to one per template_code for admin listing.
 */
public final class MessageTemplateListAggregator {

    private MessageTemplateListAggregator() {
    }

    public static List<MessageTemplate> page(
            List<MessageTemplate> templates,
            String keyword,
            MessageChannel channel,
            MessageTemplateStatus status,
            int pageNo,
            int pageSize
    ) {
        long offset = (long) (pageNo - 1) * pageSize;
        return stream(templates, keyword, channel, status)
                .sorted(Comparator.comparing(MessageTemplate::updatedAt)
                        .thenComparing(MessageTemplate::id)
                        .reversed())
                .skip(offset)
                .limit(pageSize)
                .toList();
    }

    public static long count(
            List<MessageTemplate> templates,
            String keyword,
            MessageChannel channel,
            MessageTemplateStatus status
    ) {
        return stream(templates, keyword, channel, status).count();
    }

    public static Stream<MessageTemplate> stream(
            List<MessageTemplate> templates,
            String keyword,
            MessageChannel channel,
            MessageTemplateStatus status
    ) {
        Objects.requireNonNull(templates, "templates must not be null");
        return templates.stream()
                .collect(Collectors.groupingBy(MessageTemplate::templateCode))
                .values()
                .stream()
                .map(versions -> selectHead(effectiveVersionsForStatus(versions, status), status))
                .flatMap(Optional::stream)
                .filter(template -> matchesKeyword(template, keyword))
                .filter(template -> channel == null || template.supportsChannel(channel))
                .filter(template -> status == null || template.status() == status);
    }

    public static List<MessageTemplate> effectiveVersions(List<MessageTemplate> versions) {
        Objects.requireNonNull(versions, "versions must not be null");
        boolean hasTenantVersions = versions.stream().anyMatch(template -> template.tenantId() != null);
        if (!hasTenantVersions) {
            return versions;
        }
        return versions.stream()
                .filter(template -> template.tenantId() != null)
                .toList();
    }

    public static List<MessageTemplate> effectivePublishedVersions(List<MessageTemplate> versions) {
        Objects.requireNonNull(versions, "versions must not be null");
        return effectiveVersions(versions.stream()
                .filter(template -> template.status() == MessageTemplateStatus.PUBLISHED)
                .toList());
    }

    private static List<MessageTemplate> effectiveVersionsForStatus(
            List<MessageTemplate> versions,
            MessageTemplateStatus status
    ) {
        if (status == MessageTemplateStatus.PUBLISHED) {
            return effectivePublishedVersions(versions);
        }
        return effectiveVersions(versions);
    }

    /**
     * Picks one row per template_code.
     * <ul>
     *   <li>{@code PUBLISHED}: highest published version</li>
     *   <li>{@code ARCHIVED}: highest archived version (if any)</li>
     *   <li>otherwise: highest non-archived version; if all archived, highest archived</li>
     * </ul>
     */
    static Optional<MessageTemplate> selectHead(List<MessageTemplate> versions, MessageTemplateStatus statusFilter) {
        if (versions == null || versions.isEmpty()) {
            return Optional.empty();
        }
        Comparator<MessageTemplate> byVersion = Comparator.comparing(MessageTemplate::version);
        if (statusFilter == MessageTemplateStatus.PUBLISHED) {
            return versions.stream()
                    .filter(template -> template.status() == MessageTemplateStatus.PUBLISHED)
                    .max(byVersion);
        }
        if (statusFilter == MessageTemplateStatus.ARCHIVED) {
            return versions.stream()
                    .filter(template -> template.status() == MessageTemplateStatus.ARCHIVED)
                    .max(byVersion);
        }
        Optional<MessageTemplate> activeHead = versions.stream()
                .filter(template -> template.status() != MessageTemplateStatus.ARCHIVED)
                .max(Comparator.comparing((MessageTemplate value) -> value.status() == MessageTemplateStatus.DRAFT).thenComparing(byVersion));
        if (activeHead.isPresent()) {
            return activeHead;
        }
        return versions.stream().max(byVersion);
    }

    private static boolean matchesKeyword(MessageTemplate template, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        String normalized = keyword.trim().toLowerCase(Locale.ROOT);
        return template.templateCode().toLowerCase(Locale.ROOT).contains(normalized)
                || template.templateName().toLowerCase(Locale.ROOT).contains(normalized);
    }
}
