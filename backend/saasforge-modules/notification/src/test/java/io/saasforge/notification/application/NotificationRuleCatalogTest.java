package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.port.NotificationRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationRuleCatalogTest {
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final NotificationRuleCatalog catalog = new NotificationRuleCatalog(repository);
    private final MessageTriggerKey trigger = MessageTriggerKey.event("test.changed", 1);

    @Test void ruleDisableAndReenableAreVisibleImmediatelyWithoutNodeInvalidationOrTtl() {
        when(repository.findEnabledEventRules(1L, 9L, trigger)).thenReturn(List.of(rule(10L, 1L, 9L)));
        assertThat(catalog.find(1L, 9L, trigger)).hasSize(1);
        when(repository.findEnabledEventRules(1L, 9L, trigger)).thenReturn(List.of());
        assertThat(catalog.find(1L, 9L, trigger)).isEmpty();
        when(repository.findEnabledEventRules(1L, 9L, trigger)).thenReturn(List.of(rule(11L, 1L, 9L)));
        assertThat(catalog.find(1L, 9L, trigger)).extracting(MessageEventRule::id).containsExactly(11L);
        verify(repository, times(3)).findEnabledEventRules(1L, 9L, trigger);
    }

    @Test void everySelectionIsAnImmutableCopyAndNewlyMatchingRulesRemainVisible() {
        var rows = new ArrayList<MessageEventRule>();
        when(repository.findEnabledEventRules(1L, 9L, trigger)).thenReturn(rows);
        var empty = catalog.find(1L, 9L, trigger);
        rows.add(rule(10L, 1L, 9L));
        var selected = catalog.find(1L, 9L, trigger);
        rows.clear();
        assertThat(empty).isEmpty();
        assertThat(selected).hasSize(1);
        assertThat(catalog.find(1L, 9L, trigger)).isEmpty();
        assertThatThrownBy(() -> selected.clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void sameTriggerInDifferentAppsAndTenantsUsesSeparateAuthoritativeQueries() {
        for (long[] owner : new long[][] {{1, 9}, {2, 9}, {1, 10}}) {
            when(repository.findEnabledEventRules(owner[0], owner[1], trigger)).thenReturn(List.of(rule(owner[0] * 100 + owner[1], owner[0], owner[1])));
            assertThat(catalog.find(owner[0], owner[1], trigger)).singleElement().satisfies(row -> {
                assertThat(row.appId()).isEqualTo(owner[0]);
                assertThat(row.tenantId()).isEqualTo(owner[1]);
            });
            verify(repository).findEnabledEventRules(owner[0], owner[1], trigger);
        }
    }

    @Test void failedReadsPropagateAndCannotCreateAnEmptyMatchOrAStaleSuccess() {
        when(repository.findEnabledEventRules(1L, 9L, trigger)).thenThrow(new IllegalStateException("database unavailable")).thenReturn(List.of());
        assertThatThrownBy(() -> catalog.find(1L, 9L, trigger)).hasMessage("database unavailable");
        assertThat(catalog.find(1L, 9L, trigger)).isEmpty();
        assertThatThrownBy(() -> catalog.find(null, 9L, trigger)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.find(1L, 0L, trigger)).isInstanceOf(IllegalArgumentException.class);
    }

    private MessageEventRule rule(Long id, Long app, Long tenant) {
        return MessageEventRule.enabled(id, app, tenant, "rule-" + id, "Rule", trigger, 0,
                "{}", "[]", "[]", "{}", "{}", null, null, 1001L, Instant.EPOCH);
    }
}
