package io.saasforge.notification.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationConfiguredRouteQueryTest {
    private static final Instant NOW = Instant.EPOCH;
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    private final MetadataRevisionRepository history = mock(MetadataRevisionRepository.class);
    private final MetadataPublicationHeadRepository heads = mock(MetadataPublicationHeadRepository.class);
    private final MessageEventRuleMetadataSchema schema = new MessageEventRuleMetadataSchema(new MetadataSnapshotCodec());
    private final io.saasforge.notification.port.NotificationHttpRepository httpDeliveries = mock(io.saasforge.notification.port.NotificationHttpRepository.class);
    private final NotificationConfiguredRouteQuery query = new NotificationConfiguredRouteQuery(notifications, jobs, history, heads, schema, httpDeliveries);
    private SecurityContext context(Long app) {
        return SecurityContext.systemExecution(new TenantContext(1L,"fixture","ORGANIZATION","Fixture",1),
                new AppContext(app,"fixture-"+app,"Fixture",1),"trace","event:fixture");
    }
    private void fixture(Long app, MessageRequestSource source) {
        fixture(app, source, MessageChannel.INBOX, "notification:delivery:91");
    }
    private void fixture(Long app, MessageRequestSource source, MessageChannel channel, String jobKey) {
        var context = context(app);
        var job = AsyncJob.create(new SubmitAsyncJobCommand(1L, app, NotificationSendJobHandler.JOB_TYPE,"message_delivery","91", Map.of("deliveryId","91"),3,
                jobKey, AsyncJobTriggerMode.MQ,0,null).withTriggerReference("primary"), 501L, AsyncJobRequester.system(),"trace",NOW);
        when(jobs.lockById(io.saasforge.security.ExecutionScope.APP,1L,app,501L)).thenReturn(Optional.of(job));
        var delivery = MessageDelivery.pending(91L,1L,81L, channel,71L,"fixture",1,MessageContentFormat.PLAIN_TEXT,
                channel == MessageChannel.HTTP_CALLBACK ? RecipientType.HTTP_CALLBACK_TARGET : RecipientType.SYS_USER,
                channel == MessageChannel.HTTP_CALLBACK ? "40" : "7",null,null,false,null,"body","{}",
                channel == MessageChannel.HTTP_CALLBACK ? 40L : null,0,NOW);
        when(notifications.findDeliveryById(1L,91L)).thenReturn(Optional.of(delivery));
        when(httpDeliveries.findDelivery(app,1L,91L)).thenReturn(Optional.of(httpBinding(app)));
        var request = MessageRequest.create(81L,1L,app,source,"fixture","fixture.ready",source==MessageRequestSource.EVENT?42L:null,MessageType.TRANSACTIONAL,"fixture","1","key","{}",null,"trace","SYSTEM",null,context.executionReference(),NOW)
                .withRoutingSource(source==MessageRequestSource.EVENT?401L:null,"primary");
        when(notifications.findRequestById(1L,app,81L)).thenReturn(Optional.of(request));
        var rule = MessageEventRule.enabled(42L,app,1L,"fixture","Fixture", MessageTriggerKey.event("fixture.ready",1),0,"{}","[]","[]","[]","{}","{}","fixture",null,7L,NOW).withMqBindingCode("primary");
        when(notifications.lockExactEventRule(app,1L,42L)).thenReturn(Optional.of(rule));
        when(notifications.findEventRuleById(app,1L,42L)).thenReturn(Optional.of(rule));
        var identity = MessageEventRulePublicationCoordinator.identity(rule);
        when(heads.find(identity)).thenReturn(Optional.of(new MetadataPublicationHead(301L,identity,null,401L,1)));
        when(heads.wasPublished(identity,401L)).thenReturn(true);
        var snapshot = schema.snapshot(rule);
        when(history.findTenant(app,1L,"MESSAGE_EVENT_RULE","42",401L)).thenReturn(Optional.of(new MetadataRevision(401L,identity,1,null,MetadataOperation.CREATE,snapshot,null,7L,app,1L,NOW,null,null,"digest",null)));
    }
    private io.saasforge.notification.domain.http.NotificationHttpDelivery httpBinding(Long app) {
        return new io.saasforge.notification.domain.http.NotificationHttpDelivery(601L,app,1L,81L,91L,
                40L,0,50L,0,"/hook","https://example.com","","/hook","a".repeat(64),"b".repeat(64),
                "notification:91",false,1,null,NOW,NOW.plusSeconds(300),0);
    }

    @ParameterizedTest @ValueSource(longs={11L,22L})
    void exactPersistedPublishedSourceAuthorizesWithoutAUserIdentity(Long app) {
        fixture(app,MessageRequestSource.EVENT);
        assertThatCode(() -> query.requireForJob(context(app),91L,501L,"primary")).doesNotThrowAnyException();
    }
    @ParameterizedTest @ValueSource(longs={11L,22L})
    void firstHttpGenerationUsesTheSamePublishedRuleAuthorityWithoutLegacyJobKeys(Long app) {
        fixture(app, MessageRequestSource.EVENT, MessageChannel.HTTP_CALLBACK, "notification:delivery:91:http:1");
        assertThatCode(() -> query.requireForJob(context(app),91L,501L,"primary")).doesNotThrowAnyException();
    }

    @ParameterizedTest @ValueSource(strings={"MISSING","BOUND","GENERATION","APP","TENANT","REQUEST","DELIVERY","ACCOUNT","VERSION"})
    void httpRuleAuthorityCannotAuthorizeAnAbsentReusedOrForeignAcceptance(String changed) {
        fixture(11L, MessageRequestSource.EVENT, MessageChannel.HTTP_CALLBACK, "notification:delivery:91:http:1");
        long deliveryId = changed.equals("DELIVERY") ? 92L : 91L;
        var wrong = new io.saasforge.notification.domain.http.NotificationHttpDelivery(601L,
                changed.equals("APP") ? 22L : 11L, changed.equals("TENANT") ? 2L : 1L,
                changed.equals("REQUEST") ? 82L : 81L, deliveryId, changed.equals("ACCOUNT") ? 41L : 40L,
                0,50L,0,"/hook","https://example.com","","/hook","a".repeat(64),"b".repeat(64),
                "notification:"+deliveryId,false,changed.equals("GENERATION") ? 2 : 1,
                changed.equals("BOUND") ? 501L : null,NOW,NOW.plusSeconds(300),changed.equals("VERSION") ? 1 : 0);
        when(httpDeliveries.findDelivery(11L,1L,91L)).thenReturn(changed.equals("MISSING") ? Optional.empty() : Optional.of(wrong));
        assertThatThrownBy(() -> query.requireForJob(context(11L),91L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
    }

    @ParameterizedTest @ValueSource(strings={"notification:delivery:91","notification:delivery:91:http:2"})
    void httpRuleAuthorityRejectsLegacyAndLaterGenerationKeys(String key) {
        fixture(11L, MessageRequestSource.EVENT, MessageChannel.HTTP_CALLBACK, key);
        assertThatThrownBy(() -> query.requireForJob(context(11L),91L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
    }

    @Test void aNonHttpChannelCannotUseHttpGenerationAuthority() {
        fixture(11L, MessageRequestSource.EVENT, MessageChannel.INBOX, "notification:delivery:91:http:1");
        assertThatThrownBy(() -> query.requireForJob(context(11L),91L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
    }

    @Test void aManualRequestOrAnotherAppCannotSelfDeclareRuleAuthority() {
        fixture(11L,MessageRequestSource.MANUAL);
        assertThatThrownBy(() -> query.requireForJob(context(11L),91L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
        fixture(11L,MessageRequestSource.EVENT);
        assertThatThrownBy(() -> query.requireForJob(context(22L),91L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
        assertThatThrownBy(() -> query.requireForJob(context(11L),91L,501L,"secondary")).hasMessageContaining("SOURCE_INVALID");
        assertThatThrownBy(() -> query.requireForJob(context(11L),92L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
    }
    @Test void anUnpublishedOrChangedRevisionCannotAuthorizeFirstAdmission() {
        fixture(11L,MessageRequestSource.EVENT);
        var identity = MessageEventRulePublicationCoordinator.identity(11L,1L,42L);
        when(heads.wasPublished(identity,401L)).thenReturn(false);
        assertThatThrownBy(() -> query.requireForJob(context(11L),91L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
        when(heads.wasPublished(identity,401L)).thenReturn(true);
        when(heads.find(identity)).thenReturn(Optional.of(new MetadataPublicationHead(301L,identity,null,402L,2)));
        assertThatThrownBy(() -> query.requireForJob(context(11L),91L,501L,"primary")).hasMessageContaining("SOURCE_INVALID");
    }
}
