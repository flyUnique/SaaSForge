package io.saasforge.notification.adapter.channel.dingtalk;

import io.saasforge.notification.port.dingtalk.DingTalkRobotResponse;
import java.net.URI;
import java.time.Instant;

public interface DingTalkRobotGateway {
    DingTalkRobotResponse send(URI publicEndpoint, DingTalkRobotRequest request,
            String accessToken, byte[] signingKey, Instant deadline, Runnable beforeSend);
}
