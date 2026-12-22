package io.saasforge.app.im.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.approval.AgentApprovalPreviewService;
import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.app.im.agent.ImAgentBridge;
import io.saasforge.app.im.agent.ImApprovalBridge;
import io.saasforge.app.credential.im.ImChannelCredentialAuthority;
import io.saasforge.app.credential.im.ImChannelCredentialCutover;
import io.saasforge.app.credential.im.ImChannelCredentialSlots;
import io.saasforge.app.credential.im.ImOutboundClaimStore;
import io.saasforge.app.credential.im.ManagedImChannelCredentials;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import org.springframework.context.annotation.Lazy;
import io.saasforge.app.im.channel.ImDestinationPolicy;
import io.saasforge.app.im.channel.ImHttpReceipt;
import io.saasforge.app.im.channel.ImHttpTransport;
import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.app.im.channel.SignedImBindingProofVerifier;
import io.saasforge.app.im.channel.SignedImDeliveryAdapter;
import io.saasforge.app.im.files.ImAttachmentDraftService;
import io.saasforge.app.im.jobs.ImAsyncJobHandler;
import io.saasforge.app.im.jobs.ImDurableWorkScheduler;
import io.saasforge.app.im.operations.ImOperationsMetrics;
import io.saasforge.app.im.provider.DingTalkCardJobs;
import io.saasforge.app.im.provider.ImProviderConfiguration;
import io.saasforge.app.im.provider.ImProviderDelivery;
import io.saasforge.app.im.operations.JdbcImOperationalQuery;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.security.JdbcImScopeAuthority;
import io.saasforge.app.im.security.ImIdentityAdapter;
import io.saasforge.app.im.security.ImIdentitySnapshotStore;
import io.saasforge.app.im.security.ImReferenceAuthorization;
import io.saasforge.app.im.security.PersistentImIdentitySnapshotStore;
import io.saasforge.app.im.web.ImApiService;
import io.saasforge.app.im.web.ImIngressService;
import io.saasforge.app.im.web.ImRequestCodec;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.im.adapter.json.JsonImContentCodec;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImActionService;
import io.saasforge.im.application.ImConfigurationService;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImDeliveryService;
import io.saasforge.im.application.ImDispatchService;
import io.saasforge.im.application.ImFeedbackService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.application.ImOperationalDiagnosticsService;
import io.saasforge.im.application.ImSubmissionGuard;
import io.saasforge.im.autoconfigure.ImClock;
import io.saasforge.im.autoconfigure.ImTransactions;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImActionRepository;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImFeedbackRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImOperationalQueryPort;
import io.saasforge.im.port.ImContentCodec;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.net.InetAddress;
import java.util.Set;
import java.util.function.Supplier;

/** Default platform adapters, assembled when their identity and durable storage dependencies exist. */
@AutoConfiguration(afterName = {
        "io.saasforge.app.agent.config.AgentSecurityBridgeConfiguration",
        "io.saasforge.im.autoconfigure.ImFoundationAutoConfiguration",
        "io.saasforge.im.autoconfigure.ImPersistenceAutoConfiguration",
        "io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration"
}, beforeName = "io.saasforge.im.autoconfigure.ImApplicationAutoConfiguration")
@ConditionalOnBean(value = {AgentCurrentSecurityContextResolver.class, JdbcTemplate.class, FileApplicationService.class},
        name = "imTransactions")
@ConditionalOnMissingBean(ImIdentityPort.class)
@EnableConfigurationProperties(ImPlatformProperties.class)
@Import(ImProviderConfiguration.class)
public class ImPlatformConfiguration {
    @Bean
    public ImApplicationPolicy imPolicy(
            JdbcTemplate jdbc,
            AgentCurrentSecurityContextResolver currentResolver,
            ObjectProvider<io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHandler>
                    agentHandler,
            ObjectProvider<io.saasforge.asynctask.core.AsyncJobScheduler> scheduler,
            ObjectProvider<ImDurableWorkScheduler> work,
            ObjectProvider<ImAsyncJobHandler> handlers) {
        return new ImApplicationPolicy(
                new JdbcImScopeAuthority(jdbc)::isActive,
                () ->
                        agentHandler.getIfAvailable() != null
                                && scheduler.getIfAvailable() != null
                                && work.getIfAvailable() != null
                                && handlers.stream()
                                        .map(ImAsyncJobHandler::jobType)
                                        .collect(java.util.stream.Collectors.toSet())
                                        .containsAll(Set.of("IM_DISPATCH", "IM_DELIVERY")),
                currentResolver,
                new AgentRunIdentitySnapshotFactory());
    }

    @Bean
    public ImSignedProtocol imSignedProtocol(@Qualifier("imClock") ImClock clock) {
        return new ImSignedProtocol(clock.clock());
    }

    @Bean
    public ImRequestCodec imRequestCodec() {
        return new ImRequestCodec();
    }

    @Bean
    @Lazy(false)
    public ImChannelCredentialSlots imChannelCredentialSlots(JdbcTemplate jdbc,
            CredentialAdoptionReadiness readiness, Environment environment) {
        ImChannelCredentialCutover.requireReady(readiness, jdbc, environment);
        return new ImChannelCredentialSlots(jdbc);
    }

    @Bean
    public ImOutboundClaimStore imOutboundClaimStore(JdbcTemplate jdbc) {
        return new ImOutboundClaimStore(jdbc);
    }

    @Bean
    public ImChannelCredentialAuthority imChannelCredentialAuthority(ImConfigurationRepository channels,
            ImConversationRepository conversations, ImDeliveryRepository deliveries, ImMessageRepository messages,
            ImDispatchRepository dispatches, ImContentCodec payloads, ObjectProvider<ImIdentityPort> identities, ImChannelCredentialSlots slots,
            ImOutboundClaimStore claims, ImApplicationPolicy policy, CurrentCredentialUser users, AuthorizationPort authorization,
            AppContextResolver apps,
            IamTenantService tenants, @Qualifier("imClock") ImClock clock) {
        return new ImChannelCredentialAuthority(channels, conversations, deliveries, messages, dispatches, payloads, identities,
                slots, claims, policy, users, authorization, apps, tenants, clock.clock());
    }

    @Bean
    public ManagedImChannelCredentials imChannelCredentials(ImChannelCredentialSlots slots, ImOutboundClaimStore claims,
            ImChannelCredentialAuthority authority, CredentialRepository records, CredentialBindingRepository bindings,
            CredentialBindingService writes, CredentialAccessService access, CredentialUnitOfWork transactions,
            ImSignedProtocol protocol, ObjectMapper json, @Qualifier("imClock") ImClock clock) {
        return new ManagedImChannelCredentials(slots, claims, authority, records, bindings, writes, access, transactions,
                protocol, new ImHttpReceipt(protocol, json), clock.clock());
    }

    @Bean
    public ImDestinationPolicy imDestinationPolicy(ImPlatformProperties properties) {
        return new ImDestinationPolicy(properties.approvedOrigins(), InetAddress::getAllByName);
    }

    @Bean
    public ImIdentitySnapshotStore imIdentitySnapshots(
            JdbcTemplate jdbc,
            ObjectMapper json,
            @Qualifier("imIds") Supplier<Long> ids,
            @Qualifier("imClock") ImClock clock) {
        return new PersistentImIdentitySnapshotStore(jdbc, json, ids, clock.clock());
    }

    @Bean
    public ImIdentityAdapter imIdentityAdapter(
            ImIdentitySnapshotStore snapshots,
            AgentCurrentSecurityContextResolver resolver,
            ManagedImChannelCredentials credentials,
            ImSignedProtocol protocol) {
        return new ImIdentityAdapter(
                snapshots, resolver, new SignedImBindingProofVerifier(credentials, protocol));
    }

    @Bean
    public ImContentCodec imContentCodec(ObjectMapper json) {
        return new JsonImContentCodec(json);
    }

    @Bean
    public ImAttachmentDraftService imAttachmentDrafts(
            JdbcTemplate jdbc,
            ImApplicationPolicy policy,
            ImConfigurationRepository configurations,
            ImPlatformProperties properties,
            ImConversationRepository conversations,
            ImMessageRepository messages,
            ObjectProvider<FileApplicationService> files,
            @Qualifier("imTransactions") ImTransactions tx,
            @Qualifier("imIds") Supplier<Long> ids,
            @Qualifier("imClock") ImClock clock) {
        return new ImAttachmentDraftService(
                jdbc,
                policy,
                configurations,
                conversations,
                messages,
                tx.operations(),
                ids,
                clock.clock(),
                files::getObject,
                properties.attachmentContentTypes());
    }

    @Bean
    public ImAttachmentPort imReferences(
            FileApplicationService files,
            ImPlatformProperties properties,
            ObjectProvider<ImApprovalBridge> approvals,
            ImAttachmentDraftService drafts,
            ObjectProvider<io.saasforge.app.im.agent.ImAgentSourceAccess> sources) {
        return new ImReferenceAuthorization(
                files,
                properties.attachmentContentTypes(),
                (c, s, id, action) -> approvals.getObject().authorizeReference(c, s, id, action),
                drafts::record,
                (c, s, id, r) -> sources.getObject().resolve(c, id, r));
    }

    @Bean
    public ImUiQueries imUiQueries(
            JdbcTemplate jdbc,
            ImApplicationPolicy policy,
            ImAccess access,
            AgentDefinitionRepository definitions,
            AgentAliasRepository aliases,
            AgentReleaseRepository releases,
            IamAuthenticationService iam,
            ImDispatchRepository dispatches,
            ImConversationRepository conversations) {
        return new ImUiQueries(
                jdbc,
                policy,
                access,
                definitions,
                aliases,
                releases,
                iam,
                dispatches,
                conversations);
    }

    @Bean
    public io.saasforge.app.im.agent.ImAgentSourceAccess imAgentSourceAccess(
            AgentRunRepository runs,
            AgentRunResultRepository results,
            io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver identities,
            ImApplicationPolicy policy,
            ImAccess access,
            ImUiQueries queries,
            ObjectProvider<io.saasforge.agent.port.context.AgentSessionSourcePolicy> sources,
            ObjectProvider<io.saasforge.agent.port.context.AgentOutputReferencePort> references,
            ObjectProvider<ImMessageService> messages,
            JdbcTemplate jdbc) {
        return new io.saasforge.app.im.agent.ImAgentSourceAccess(
                runs, results, identities, policy, access, queries, sources::getIfAvailable,
                references::getIfAvailable, messages::getObject, jdbc);
    }

    @Bean
    public ImAgentBridge imAgentBridge(
            ImIdentityPort identities,
            ImApplicationPolicy policy,
            ImSubmissionGuard guard,
            @Qualifier("agentTransactionOperations") TransactionOperations tx,
            AgentThreadService threadService,
            AgentRunSubmissionService submissions,
            AgentRunCancellationService cancellations,
            AgentThreadRepository threads,
            AgentRunRepository runs,
            AgentRunResultRepository results,
            AgentMessageRepository messages,
            ImMessageRepository inputs,
            AgentPayloadCodec payloads,
            ImAccess access,
            ImUiQueries queries,
            @Qualifier("imClock") ImClock clock,
            io.saasforge.app.im.agent.ImAgentSourceAccess sources,
            DingTalkCardJobs cardJobs) {
        return new ImAgentBridge(
                identities,
                policy,
                guard,
                tx,
                threadService,
                submissions,
                cancellations,
                threads,
                runs,
                results,
                messages,
                inputs,
                payloads,
                access,
                queries::dispatchByRun,
                clock.clock(),
                sources::project,
                sources::authorizeResult,
                cardJobs::scheduleForRegistration);
    }

    @Bean
    public SignedImDeliveryAdapter imSignedDelivery(
            ImConfigurationRepository configurations,
            ManagedImChannelCredentials credentials,
            ImDestinationPolicy destinations,
            ObjectMapper json,
            @Qualifier("imClock") ImClock clock,
            ImHttpTransport transport,
            ImProviderDelivery providers) {
        return new SignedImDeliveryAdapter(
                configurations,
                credentials,
                destinations,
                transport,
                json,
                clock.clock(), providers);
    }

    @Bean
    public ImDurableWorkScheduler imWorkScheduler(
            JdbcTemplate jdbc,
            AsyncJobService jobs,
            AsyncJobRepository jobRows,
            ImConversationRepository conversations,
            ImDispatchRepository dispatches,
            ImDeliveryRepository deliveries,
            @Qualifier("imTransactions") ImTransactions tx,
            @Qualifier("imIds") Supplier<Long> ids,
            @Qualifier("imClock") ImClock clock) {
        return new ImDurableWorkScheduler(
                jdbc,
                jobs,
                jobRows,
                conversations,
                dispatches,
                deliveries,
                tx.operations(),
                ids,
                clock.clock());
    }

    @Bean
    public ImAsyncJobHandler imDispatchJobHandler(
            ImDurableWorkScheduler work,
            ObjectProvider<ImDispatchService> dispatches,
            @Qualifier("imClock") ImClock clock) {
        return new ImAsyncJobHandler(
                ImDurableWorkScheduler.Kind.DISPATCH,
                work,
                (s, id) -> dispatches.getObject().tick(s, id),
                clock.clock());
    }

    @Bean
    public ImAsyncJobHandler imDeliveryJobHandler(
            ImDurableWorkScheduler work,
            ObjectProvider<ImDeliveryService> deliveries,
            @Qualifier("imClock") ImClock clock) {
        return new ImAsyncJobHandler(
                ImDurableWorkScheduler.Kind.DELIVERY,
                work,
                (s, id) -> deliveries.getObject().tick(s, id),
                clock.clock());
    }

    @Bean
    public ImApprovalBridge imApprovals(
            ImApplicationPolicy policy,
            ImIdentityPort identities,
            ImAccess access,
            ImActionService actions,
            ImActionRepository actionRows,
            AgentApprovalRepository approvals,
            AgentApprovalPreviewService previews,
            AgentApprovalService decisions,
            AgentRunRepository runs,
            ImConversationRepository conversations,
            ImMessageRepository messages,
            ImContentCodec payloads,
            JdbcTemplate jdbc,
            @Qualifier("imTransactions") ImTransactions imTx,
            @Qualifier("agentTransactionOperations") TransactionOperations agentTx,
            @Qualifier("imIds") Supplier<Long> ids,
            @Qualifier("imClock") ImClock clock) {
        return new ImApprovalBridge(
                policy,
                identities,
                access,
                actions,
                actionRows,
                approvals,
                previews,
                decisions,
                runs,
                conversations,
                messages,
                payloads,
                jdbc,
                imTx.operations(),
                agentTx,
                ids,
                clock.clock());
    }

    @Bean
    public ImIngressService imIngress(
            ImApplicationPolicy policy,
            ImConfigurationRepository configurations,
            ImIdentityPort identities,
            ImConversationService conversations,
            ImMessageService messages,
            ImUiQueries queries,
            ManagedImChannelCredentials credentials,
            ImSignedProtocol protocol,
            ImRequestCodec codec) {
        return new ImIngressService(
                policy,
                configurations,
                identities,
                conversations,
                messages,
                queries,
                credentials,
                protocol,
                codec);
    }

    @Bean
    public ImOperationsMetrics imOperationsMetrics(
            io.micrometer.core.instrument.MeterRegistry registry) {
        return new ImOperationsMetrics(registry);
    }

    @Bean
    public ImFeedbackService imFeedback(
            ImFeedbackRepository repository,
            ImApplicationPolicy policy,
            ImMessageService messages,
            @Qualifier("imTransactions") ImTransactions transactions,
            @Qualifier("imIds") Supplier<Long> ids,
            @Qualifier("imClock") ImClock clock,
            ImOperationsMetrics metrics) {
        return new ImFeedbackService(
                repository,
                messages,
                policy,
                transactions.operations(),
                ids,
                clock.clock(),
                metrics);
    }

    @Bean
    public ImOperationalQueryPort imOperationalQueries(JdbcTemplate jdbc) {
        return new JdbcImOperationalQuery(jdbc);
    }

    @Bean
    public ImOperationalDiagnosticsService imOperations(
            ImOperationalQueryPort queries,
            ImApplicationPolicy policy,
            ImMessageService messages,
            ImAccess access,
            ImOperationsMetrics metrics) {
        return new ImOperationalDiagnosticsService(policy, messages, access, queries, metrics);
    }

    @Bean
    public ImApiService imApi(
            ImApplicationPolicy policy,
            ImConfigurationService configurations,
            ImConfigurationRepository channels,
            ImConversationService conversations,
            ImMessageService messages,
            ImDeliveryService deliveries,
            ImUiQueries queries,
            ImIngressService ingress,
            ImApprovalBridge approvals,
            ImAttachmentDraftService drafts,
            ManagedImChannelCredentials credentials,
            ImDestinationPolicy destinations,
            ImAgentBridge bridge,
            ImDispatchService dispatches,
            ImDurableWorkScheduler work,
            ImFeedbackService feedback,
            ImOperationalDiagnosticsService operations,
            @Qualifier("imDispatchJobHandler") ImAsyncJobHandler dispatchHandler,
            @Qualifier("imDeliveryJobHandler") ImAsyncJobHandler deliveryHandler) {
        return new ImApiService(
                policy,
                configurations,
                channels,
                conversations,
                messages,
                deliveries,
                queries,
                ingress,
                approvals,
                drafts,
                credentials,
                destinations,
                feedback,
                operations);
    }
}
