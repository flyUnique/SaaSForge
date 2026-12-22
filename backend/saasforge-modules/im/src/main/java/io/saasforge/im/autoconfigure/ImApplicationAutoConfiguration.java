package io.saasforge.im.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import java.util.function.Supplier;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImActionRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImSubmissionGuard;
import io.saasforge.im.application.ImConfigurationService;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.application.ImActionService;

@AutoConfiguration(after = {ImFoundationAutoConfiguration.class, ImPersistenceAutoConfiguration.class})
@ConditionalOnBean(value = {ImIdentityPort.class, ImAuthorizationPort.class, ImAttachmentPort.class, ImContentCodec.class},
        name = "imTransactions")
public class ImApplicationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ImSubmissionGuard imSubmissionGuard(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImDispatchRepository dispatches, @Qualifier("imTransactions") ImTransactions transactions,
            @Qualifier("imIds") Supplier<Long> ids, @Qualifier("imClock") ImClock clock) {
        return new ImSubmissionGuard(conversations, configurations, dispatches, transactions.operations(), ids, clock.clock());
    }
    @Bean
    @ConditionalOnMissingBean
    public ImAccess imAccess(ImConversationRepository conversations, ImAuthorizationPort authorization) {
        return new ImAccess(conversations, authorization);
    }
    @Bean
    @ConditionalOnMissingBean
    public ImConfigurationService imConfigurationService(ImConfigurationRepository repository, ImAuthorizationPort authorization,
            ImIdentityPort identities, ObjectProvider<ImChannelCredentials> credentials,
            @Qualifier("imTransactions") ImTransactions transactions,
            @Qualifier("imIds") Supplier<Long> ids, @Qualifier("imClock") ImClock clock) {
        return new ImConfigurationService(repository, authorization, identities, credentials.getIfAvailable(),
                transactions.operations(), ids, clock.clock());
    }
    @Bean
    @ConditionalOnMissingBean
    public ImConversationService imConversationService(ImConversationRepository repository, ImConfigurationRepository configurations,
            ImDispatchRepository dispatches, ImMessageRepository messages, ImDeliveryRepository deliveries,
            ImAuthorizationPort authorization, ImIdentityPort identities, ImAccess access, @Qualifier("imTransactions") ImTransactions transactions,
            @Qualifier("imIds") Supplier<Long> ids, @Qualifier("imClock") ImClock clock) {
        return new ImConversationService(repository, configurations, dispatches, messages, deliveries, authorization,
                identities, access, transactions.operations(), ids, clock.clock());
    }
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(ImWorkSchedulingPort.class)
    public ImMessageService imMessageService(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImMessageRepository messages, ImDispatchRepository dispatches, ImDeliveryRepository deliveries, ImIdentityPort identities,
            ImAttachmentPort attachments, ImContentCodec payloads, ImAccess access,
            @Qualifier("imTransactions") ImTransactions transactions, @Qualifier("imIds") Supplier<Long> ids,
            @Qualifier("imClock") ImClock clock, ImWorkSchedulingPort work) {
        return new ImMessageService(conversations, configurations, messages, dispatches, deliveries, identities, attachments,
                payloads, access, transactions.operations(), ids, clock.clock(), work);
    }
    @Bean
    @ConditionalOnMissingBean
    public ImActionService imActionService(ImActionRepository actions, ImDispatchRepository dispatches,
            ImConversationRepository conversations, ImAccess access, @Qualifier("imTransactions") ImTransactions transactions,
            @Qualifier("imIds") Supplier<Long> ids, @Qualifier("imClock") ImClock clock) {
        return new ImActionService(actions, dispatches, conversations, access, transactions.operations(), ids, clock.clock());
    }
}
