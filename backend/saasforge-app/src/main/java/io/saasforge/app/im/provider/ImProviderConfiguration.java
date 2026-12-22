package io.saasforge.app.im.provider;

import io.saasforge.agent.port.context.AgentInputAttachmentPort;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.im.config.ImPlatformProperties;
import io.saasforge.app.im.provider.device.DingTalkImProviderAdapter;
import io.saasforge.app.im.provider.device.QqImProviderAdapter;
import io.saasforge.app.im.provider.device.WechatImProviderAdapter;
import io.saasforge.app.im.provider.east.FeishuImProviderAdapter;
import io.saasforge.app.im.provider.east.LarkImProviderAdapter;
import io.saasforge.app.im.provider.east.WecomImProviderAdapter;
import io.saasforge.app.im.provider.east.YunzhijiaImProviderAdapter;
import io.saasforge.app.im.provider.west.MattermostImProviderAdapter;
import io.saasforge.app.im.provider.west.SlackImProviderAdapter;
import io.saasforge.app.im.provider.west.TelegramImProviderAdapter;
import io.saasforge.app.im.provider.command.ImProviderCommands;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImIngressService;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.asynctask.adapter.trigger.ExecutorAsyncJobExecutionLane;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialKeyReferencePort;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.im.application.ImConfigurationService;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.autoconfigure.ImClock;
import io.saasforge.im.autoconfigure.ImTransactions;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.ExecutionScope;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

@Import(DingTalkCardConfiguration.class)
public class ImProviderConfiguration {
    @Bean
    ImProviderRegistry imProviderRegistry(@Qualifier("imClock") ImClock clock) {
        return new ImProviderRegistry(List.of(new DingTalkImProviderAdapter(), new FeishuImProviderAdapter(clock.clock()),
                new LarkImProviderAdapter(clock.clock()), new WecomImProviderAdapter(clock.clock()), new SlackImProviderAdapter(),
                new TelegramImProviderAdapter(), new MattermostImProviderAdapter(), new WechatImProviderAdapter(),
                new QqImProviderAdapter(), new YunzhijiaImProviderAdapter()));
    }

    @Bean
    ImProviderStore imProviderStore(JdbcTemplate jdbc, CredentialCipherPort cipher, ObjectMapper json,
            ObjectProvider<ImProviderCredentials> credentials, @Qualifier("imTransactions") ImTransactions tx) {
        return new ImProviderStore(jdbc, cipher, json, credentials::getObject, tx.operations());
    }

    @Bean
    ImProviderCredentialAuthority imProviderCredentialAuthority(ImApplicationPolicy policy, ImConfigurationRepository channels,
            ImProviderStore store, ImProviderRegistry registry, CurrentCredentialUser users, AuthorizationPort authorization) {
        return new ImProviderCredentialAuthority(policy, channels, store, registry, users, authorization);
    }

    @Bean
    ImProviderCredentials imProviderCredentials(ImProviderRegistry registry, ImProviderCredentialAuthority authority,
            ImApplicationPolicy policy, ImProviderStore store, CredentialBindingRepository bindings,
            CredentialRepository records, CredentialBindingService bindingService, CredentialManagementService management,
            CredentialAccessService access, AppContextResolver apps, IamTenantService tenants, @Qualifier("imClock") ImClock clock) {
        return new ImProviderCredentials(registry, authority, policy, store, bindings, records, bindingService, management,
                access, apps, tenants, clock.clock());
    }

    @Bean
    ImProviderAdapter.Transport imProviderTransport(ImPlatformProperties properties) {
        return new ImProviderTransport(properties.approvedOrigins());
    }

    @Bean
    ImProviderControl imProviderControl(ImApplicationPolicy policy, ImUiQueries queries,
            ImConfigurationService configuration, ImConfigurationRepository channels,
            ImProviderStore store, ImProviderRegistry registry, ImProviderCredentials credentials, @Qualifier("imClock") ImClock clock) {
        return new ImProviderControl(policy, queries, configuration, channels, store, registry, credentials, clock.clock());
    }

    @Bean
    ImProviderAttachments imProviderAttachments(FileApplicationService files, ImPlatformProperties properties) {
        return new ImProviderAttachments(files, properties.attachmentContentTypes());
    }

    @Bean
    AgentInputAttachmentPort imProviderAgentInputAttachments(ImUiQueries queries, ObjectProvider<ImMessageService> messages,
            ImConversationRepository conversations, ImConfigurationRepository channels, AgentRunRepository runs,
            FileApplicationService files, ImPlatformProperties properties) {
        return new ImProviderAgentInputAttachments(queries, messages::getObject, conversations, channels, runs, files,
                properties.attachmentContentTypes());
    }

    @Bean
    AsyncJobExecutionLane imProviderJobExecutionLane(@Qualifier("asyncJobTriggerExecutor") Executor executor) {
        return new ExecutorAsyncJobExecutionLane(executor, job -> job.executionScope() == ExecutionScope.APP
                && (ImProviderJobScheduler.Kind.IM_PROVIDER_ATTACHMENT.name().equals(job.jobType())
                        || ImProviderJobScheduler.Kind.IM_DINGTALK_CARD.name().equals(job.jobType())));
    }

    @Bean
    ImProviderJobScheduler imProviderJobScheduler(AsyncJobService jobs, AsyncJobRepository rows,
            @Qualifier("imClock") ImClock clock, @Qualifier("imTransactions") ImTransactions transactions) {
        return new ImProviderJobScheduler(jobs, rows, clock.clock(), transactions.operations());
    }

    @Bean
    ImProviderAttachmentInbox imProviderAttachmentInbox(JdbcTemplate jdbc, ImConfigurationRepository channels,
            CredentialCipherPort cipher, ObjectMapper json, @Qualifier("imTransactions") ImTransactions tx,
            @Qualifier("imIds") Supplier<Long> ids, ImProviderJobScheduler jobs) {
        return new ImProviderAttachmentInbox(jdbc, channels, tx.operations(), cipher, json, ids, jobs);
    }

    @Bean
    ImProviderAttachmentJobs imProviderAttachmentJobs(ImProviderAttachmentInbox inbox, ImProviderRuntime runtime,
            ImProviderJobScheduler jobs, ImApplicationPolicy policy, @Qualifier("imClock") ImClock clock) {
        return new ImProviderAttachmentJobs(inbox, runtime, jobs, policy, clock.clock());
    }

    @Bean
    FileMutationGuard imProviderFileMutationGuard() {
        return (asset, binding, action) -> {
            if (ImProviderAttachments.BIZ_TYPE.equals(binding.bizType())) {
                throw new FileAccessDeniedException("provider attachment is an immutable message input");
            }
        };
    }

    @Bean
    ImProviderCommands imProviderCommands(JdbcTemplate jdbc, ImConfigurationRepository channels,
            ImConversationRepository conversations, ImDispatchRepository dispatches, ImMessageRepository messages,
            ImIdentityPort identities, ImApplicationPolicy policy, ImUiQueries queries, ImConversationService conversationService,
            ImMessageService messageService, ImAgentPort agent, ImProviderAttachmentInbox attachmentInbox,
            @Qualifier("imTransactions") ImTransactions tx,
            @Qualifier("imClock") ImClock clock) {
        return new ImProviderCommands(jdbc, tx.operations(), channels, conversations, dispatches, messages,
                identities, policy, queries, conversationService, messageService, agent, clock.clock(), attachmentInbox::hasPending);
    }

    @Bean
    ImProviderRuntime imProviderRuntime(ImConfigurationRepository channels, ImProviderStore store, ImProviderRegistry registry,
            ImProviderAdapter.Transport transport, ImIngressService ingress, ImApplicationPolicy policy,
            ImProviderCommands commands, ImProviderAttachments attachments, ImProviderAttachmentInbox attachmentInbox,
            @Qualifier("imClock") ImClock clock) {
        return new ImProviderRuntime(channels, store, registry, transport, ingress, policy, commands, attachments,
                attachmentInbox, clock.clock());
    }

    @Bean
    public ImProviderDelivery imProviderDelivery(ImProviderStore store, ImProviderRegistry registry,
            ImProviderAdapter.Transport transport, ImIdentityPort identities, ImApplicationPolicy policy,
            ImProviderAttachments attachments, DingTalkCardDelivery cards,
            @Qualifier("imTransactions") ImTransactions tx, @Qualifier("imClock") ImClock clock) {
        return new ImProviderDelivery(store, registry, transport, identities, policy, tx.operations(), clock.clock(), attachments, cards);
    }

    @Bean
    ImProviderEnrollmentService imProviderEnrollmentService(ImApplicationPolicy policy, ImUiQueries queries,
            ImProviderControl control, ImProviderRegistry registry, ImProviderAdapter.Transport transport, JdbcTemplate jdbc,
            CredentialCipherPort cipher, ObjectMapper json, @Qualifier("imTransactions") ImTransactions tx,
            @Qualifier("imIds") Supplier<Long> ids, @Qualifier("imClock") ImClock clock) {
        return new ImProviderEnrollmentService(policy, queries, control, registry, transport, jdbc,
                cipher, json, tx.operations(), ids, clock.clock());
    }

    @Bean
    ImProviderKeyMaintenance imProviderKeyMaintenance(JdbcTemplate jdbc, CredentialCipherPort cipher,
            ImApplicationPolicy policy, @Qualifier("imTransactions") ImTransactions tx) {
        return new ImProviderKeyMaintenance(jdbc, cipher, policy, tx.operations());
    }

    @Bean
    CredentialKeyReferencePort imProviderKeyReferences(JdbcTemplate jdbc) {
        return key -> jdbc.queryForObject("""
                select (select count(*) from im_provider_channel where secret_key_version=?)
                     + (select count(*) from im_provider_reply_address where address_key_version=?)
                     + (select count(*) from im_provider_enrollment where state_key_version=?)
                     + (select count(*) from im_provider_attachment_inbox where event_key_version=?)
                """, Long.class, key, key, key, key);
    }
}
