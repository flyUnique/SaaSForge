package io.saasforge.notification.adapter.channel.dingtalk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingTalkRobotTargetTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "https://oapi.dingtalk.com/robot/send?access_token=synthetic",
            "https://oapi.dingtalk.com/robot/send?%61ccess_token=synthetic",
            "https://oapi.dingtalk.com/robot/send?site=one&site=two",
            "https://oapi.dingtalk.com/robot/send?site=two%3Baccess_token%3Dsynthetic",
            "https://oapi.dingtalk.com/robot/send?site=two&timestamp=1",
            "https://robot-user@oapi.dingtalk.com/robot/send",
            "https://oapi.dingtalk.com/robot/send#fragment",
            "http://oapi.dingtalk.com/robot/send"
    })
    void rejectsAmbiguousOrSecretBearingPublicEndpoints(String endpoint) {
        assertThatThrownBy(() -> DingTalkRobotTarget.publicEndpoint(endpoint)).hasMessage("DINGTALK_ROBOT_TARGET_INVALID");
    }

    @Test
    void extractsExactlyOneTokenAndPreservesTheExplicitLegacyPublicTarget() {
        var legacy = DingTalkRobotTarget.legacyEndpoint(
                "https://robot-relay.example:8443/alternate/robot?site=two&access_token=synthetic%2Btoken&region=east");
        assertThat(legacy.endpoint().toASCIIString()).isEqualTo("https://robot-relay.example:8443/alternate/robot?site=two&region=east");
        assertThat(legacy.accessToken()).isEqualTo("synthetic+token");
        assertThat(DingTalkRobotTarget.standard(legacy.endpoint())).isFalse();
        assertThat(DingTalkRobotTarget.standard(DingTalkRobotTarget.publicEndpoint("https://oapi.dingtalk.com/robot/send"))).isTrue();
        assertThatThrownBy(() -> DingTalkRobotTarget.legacyEndpoint(
                "https://oapi.dingtalk.com/robot/send?access_token=synthetic&%61ccess_token=shadow"))
                .hasMessage("DINGTALK_ROBOT_TARGET_INVALID");
    }
}
