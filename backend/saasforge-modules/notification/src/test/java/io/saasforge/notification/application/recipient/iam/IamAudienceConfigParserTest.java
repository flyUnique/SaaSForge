package io.saasforge.notification.application.recipient.iam;

import io.saasforge.notification.application.NotificationException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IamAudienceConfigParserTest {

    private final IamAudienceConfigParser parser = new IamAudienceConfigParser();

    @Test
    void parsesSelectedAudience() {
        IamAudienceConfig config = parser.parse(Map.of(
                "audienceMode", "SELECTED",
                "userIds", List.of("1001", "1002"),
                "roleIds", List.of("5001"),
                "orgIds", List.of("2001"),
                "includeChildOrgs", true,
                "onlyActiveUsers", true
        ));

        assertThat(config.audienceMode()).isEqualTo(IamAudienceMode.SELECTED);
        assertThat(config.userIds()).containsExactly(1001L, 1002L);
        assertThat(config.roleIds()).containsExactly(5001L);
        assertThat(config.orgIds()).containsExactly(2001L);
        assertThat(config.includeChildOrgs()).isTrue();
        assertThat(config.onlyActiveUsers()).isTrue();
    }

    @Test
    void rejectsSelectedAudienceWithoutSelectors() {
        assertThatThrownBy(() -> parser.parse(Map.of(
                "audienceMode", "SELECTED",
                "onlyActiveUsers", true
        )))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("at least one audience selector is required");
    }

    @Test
    void rejectsAllUsersWithSelectors() {
        assertThatThrownBy(() -> parser.parse(Map.of(
                "audienceMode", "ALL_ACTIVE_USERS",
                "userIds", List.of("1001"),
                "onlyActiveUsers", true
        )))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("all active users audience cannot contain selectors");
    }

    @Test
    void rejectsInactiveAudienceConfig() {
        assertThatThrownBy(() -> parser.parse(Map.of(
                "audienceMode", "ALL_ACTIVE_USERS",
                "onlyActiveUsers", false
        )))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("onlyActiveUsers must be true");
    }

    @Test
    void rejectsNonPositiveSelectorIds() {
        assertThatThrownBy(() -> parser.parse(Map.of(
                "audienceMode", "SELECTED",
                "userIds", List.of("0"),
                "onlyActiveUsers", true
        )))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("userIds must contain positive ids");
    }
}
