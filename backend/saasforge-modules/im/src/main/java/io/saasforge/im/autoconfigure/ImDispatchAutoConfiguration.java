package io.saasforge.im.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Qualifier;
import java.util.function.Supplier;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.im.application.ImDispatchService;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImMessageService;

@AutoConfiguration(after = ImApplicationAutoConfiguration.class)
@ConditionalOnBean({ImMessageService.class, ImAgentPort.class})
public class ImDispatchAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ImDispatchService imDispatchService(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImMessageRepository messages, ImDispatchRepository dispatches, ImDeliveryRepository deliveries,
            ImIdentityPort identities, ImAttachmentPort attachments, ImContentCodec payloads,
            ImAgentPort agent, ImAccess access, @Qualifier("imIds") Supplier<Long> ids, @Qualifier("imTransactions") ImTransactions transactions,
            @Qualifier("imClock") ImClock clock, ImWorkSchedulingPort work) {
        return new ImDispatchService(conversations, configurations, messages, dispatches, deliveries,
                identities, attachments, payloads, agent, access, transactions.operations(), ids, clock.clock(), work);
    }
}
