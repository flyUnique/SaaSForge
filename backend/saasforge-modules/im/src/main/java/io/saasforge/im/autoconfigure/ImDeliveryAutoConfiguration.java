package io.saasforge.im.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.application.ImDeliveryService;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImMessageService;

@AutoConfiguration(after = ImApplicationAutoConfiguration.class)
@ConditionalOnBean({ImMessageService.class, ImDeliveryPort.class})
public class ImDeliveryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ImDeliveryService imDeliveryService(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImMessageRepository messages, ImDispatchRepository dispatches, ImDeliveryRepository deliveries,
            ImIdentityPort identities, ImAttachmentPort attachments, ImContentCodec payloads,
            ImDeliveryPort transport, ImAccess access, ObjectProvider<ImChannelCredentials> credentials, @Qualifier("imTransactions") ImTransactions transactions,
            @Qualifier("imClock") ImClock clock) {
        return new ImDeliveryService(conversations, configurations, messages, dispatches, deliveries,
                identities, attachments, payloads, transport, access, credentials.getIfAvailable(), transactions.operations(), clock.clock());
    }
}
