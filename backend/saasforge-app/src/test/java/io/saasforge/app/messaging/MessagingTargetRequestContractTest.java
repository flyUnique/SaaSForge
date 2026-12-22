package io.saasforge.app.messaging;

import io.saasforge.app.asyncjob.web.AsyncJobController;
import io.saasforge.app.notification.web.NotificationRequestController;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

class MessagingTargetRequestContractTest {
    @Test void acceptsAnOptionalLogicalMqBindingWithoutClientScopeOrActorFields() {
        var json=JsonMapper.builder().findAndAddModules().build();
        var notification=json.readValue("{\"messageType\":\"TRANSACTIONAL\",\"bizType\":\"fixture\",\"bizId\":\"object\",\"variables\":{},\"templateBindings\":[],\"recipientStrategies\":[],\"idempotencyKey\":\"key\",\"rateLimitSeconds\":0,\"mqBindingCode\":\"cluster-a\"}",NotificationRequestController.SendManualRequest.class);
        assertThat(notification.mqBindingCode()).isEqualTo("cluster-a");
        var task=json.readValue("{\"jobType\":\"fixture\",\"bizType\":\"fixture\",\"bizId\":\"object\",\"payload\":{},\"maxAttempts\":3,\"triggerMode\":\"MQ\",\"triggerReference\":\"cluster-a\"}",AsyncJobController.CreateAsyncJobRequest.class);
        assertThat(task.triggerReference()).isEqualTo("cluster-a");
    }
}
