package io.saasforge.notification.adapter;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MessageTemplateListAggregatorTest {
    @Test void installationPublicationDoesNotHideAnExistingAuthorDraft() {
        var authored = draft(1L, "installed", 2);
        var installed = draft(2L, "installed", 3).publish(1001L, Instant.parse("2026-10-05T00:00:00Z"));
        assertThat(MessageTemplateListAggregator.page(List.of(authored, installed), null, null, null, 1, 20)).containsExactly(authored);
        assertThat(MessageTemplateListAggregator.page(List.of(authored, installed), null, null, MessageTemplateStatus.PUBLISHED, 1, 20)).containsExactly(installed);
    }

    @Test
    void selectsMaxVersionHeadAndPublishedLiveRow() {
        MessageTemplate publishedV1 = draft(1L, "code_a", 1).publish(
                1001L,
                Instant.parse("2026-07-01T00:00:00Z")
        );
        MessageTemplate draftV2 = draft(2L, "code_a", 2);
        MessageTemplate other = draft(3L, "code_b", 1);

        List<MessageTemplate> templates = List.of(publishedV1, draftV2, other);

        assertThat(MessageTemplateListAggregator.page(templates, null, null, null, 1, 20))
                .extracting(MessageTemplate::id)
                .containsExactlyInAnyOrder(2L, 3L);

        assertThat(MessageTemplateListAggregator.page(
                templates, null, null, MessageTemplateStatus.PUBLISHED, 1, 20
        )).containsExactly(publishedV1);

        assertThat(MessageTemplateListAggregator.count(templates, "code_a", MessageChannel.SMS, null))
                .isEqualTo(1L);
    }

    @Test
    void publishedViewFallsBackToSharedPublishedWhenTenantHasOnlyDraftOverride() {
        MessageTemplate sharedPublished = draft(4L, null, "code_a", 1)
                .publish(
                        1001L,
                        Instant.parse("2026-07-01T00:00:00Z")
                );
        MessageTemplate tenantDraft = draft(5L, 1L, "code_a", 1);
        List<MessageTemplate> templates = List.of(sharedPublished, tenantDraft);

        assertThat(MessageTemplateListAggregator.page(templates, null, null, null, 1, 20))
                .containsExactly(tenantDraft);

        assertThat(MessageTemplateListAggregator.page(
                templates, null, null, MessageTemplateStatus.PUBLISHED, 1, 20
        )).containsExactly(sharedPublished);
    }

    @Test
    void prefersNonArchivedHeadWhenHigherVersionIsArchived() {
        MessageTemplate publishedV1 = draft(1L, "code_a", 1).publish(
                1001L,
                Instant.parse("2026-07-01T00:00:00Z")
        );
        MessageTemplate archivedV2 = draft(2L, "code_a", 2).publish(
                1001L,
                Instant.parse("2026-07-02T00:00:00Z")
        )
                .archive(
                        1001L,
                        Instant.parse("2026-07-03T00:00:00Z")
                );

        List<MessageTemplate> templates = List.of(publishedV1, archivedV2);

        assertThat(MessageTemplateListAggregator.page(templates, null, null, null, 1, 20))
                .containsExactly(publishedV1);

        assertThat(MessageTemplateListAggregator.page(
                templates, null, null, MessageTemplateStatus.ARCHIVED, 1, 20
        )).containsExactly(archivedV2);

        assertThat(MessageTemplateListAggregator.page(
                templates, null, null, MessageTemplateStatus.PUBLISHED, 1, 20
        )).containsExactly(publishedV1);
    }

    @Test
    void fallsBackToArchivedHeadWhenAllVersionsAreArchived() {
        MessageTemplate archivedV1 = draft(1L, "code_a", 1).publish(
                1001L,
                Instant.parse("2026-07-01T00:00:00Z")
        )
                .archive(
                        1001L,
                        Instant.parse("2026-07-02T00:00:00Z")
                );
        MessageTemplate archivedV2 = draft(2L, "code_a", 2).publish(
                1001L,
                Instant.parse("2026-07-03T00:00:00Z")
        )
                .archive(
                        1001L,
                        Instant.parse("2026-07-04T00:00:00Z")
                );

        assertThat(MessageTemplateListAggregator.page(
                List.of(archivedV1, archivedV2), null, null, null, 1, 20
        )).containsExactly(archivedV2);
    }

    private static MessageTemplate draft(Long id, String code, int version) {
        return draft(id, 1L, code, version);
    }

    private static MessageTemplate draft(Long id, Long tenantId, String code, int version) {
        return MessageTemplate.draft(
                id,
                1L,
                tenantId,
                code,
                "name-" + code,
                MessageChannel.SMS,
                MessageType.VERIFICATION,
                "zh-CN",
                version,
                null,
                "body",
                null,
                "{}",
                "{}",
                1001L,
                Instant.parse("2026-07-0" + id + "T00:00:00Z")
        );
    }
}
