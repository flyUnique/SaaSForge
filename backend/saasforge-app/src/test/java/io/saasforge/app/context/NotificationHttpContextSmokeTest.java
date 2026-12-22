package io.saasforge.app.context;

import io.saasforge.app.notification.http.NotificationHttpConfiguration;
import io.saasforge.app.credential.http.HttpExecutionOwnerPolicy;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.httpclient.autoconfigure.HttpClientRuntimeAutoConfiguration;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.core.app.IamTenantAppGrant;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.notification.autoconfigure.NotificationHttpAutoConfiguration;
import io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration;
import io.saasforge.notification.autoconfigure.NotificationMessagingAutoConfiguration;
import io.saasforge.notification.application.http.NotificationHttpExecutionService;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationHttpContextSmokeTest {
    @Test void appPoliciesAssembleWithRealCapabilityRuntimeAndRestoreOnlyActiveGrantedScope() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class,
                EventRuntimeAutoConfiguration.class,HttpClientRuntimeAutoConfiguration.class,NotificationHttpAutoConfiguration.class,
                NotificationRuntimeAutoConfiguration.class,NotificationMessagingAutoConfiguration.class))
                .withUserConfiguration(NotificationHttpConfiguration.class)
                .withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class))
                .withBean(HttpEndpointProfileRepository.class,()->mock(HttpEndpointProfileRepository.class))
                .withBean(NotificationRepository.class,()->mock(NotificationRepository.class))
                .withBean(JdbcTemplate.class,()->mock(JdbcTemplate.class))
                .withBean(PlatformTransactionManager.class,()->new org.springframework.jdbc.datasource.DataSourceTransactionManager(mock(javax.sql.DataSource.class)))
                .withBean(AppContextResolver.class,()->id->new AppContext(id,"app-"+id,"App",1L))
                .withBean(IamTenantService.class,()->mock(IamTenantService.class))
                .withBean(IamAppRepository.class,()->mock(IamAppRepository.class))
                .withBean(CurrentCredentialUser.class,()->mock(CurrentCredentialUser.class))
                .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class,
                        ()->mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(NotificationHttpExecutionService.class);
                    assertThat(context).hasSingleBean(HttpExecutionOwnerPolicy.class);
                    var jobs=mock(AsyncJob.class);when(jobs.executionScope()).thenReturn(ExecutionScope.APP);
                    when(jobs.jobId()).thenReturn(99L);when(jobs.tenantId()).thenReturn(7L);when(jobs.sourceAppId()).thenReturn(11L);
                    var grant=new IamTenantAppGrant(1L,7L,11L,"ACTIVE",Instant.EPOCH,null,Instant.EPOCH,Instant.EPOCH,0L);
                    when(context.getBean(IamAppRepository.class).findGrantsByTenantId(7L)).thenReturn(List.of(grant));
                    when(context.getBean(IamTenantService.class).requireActiveTenantContext(7L)).thenReturn(new TenantContext(7L,"real-tenant","BUSINESS","Actual tenant",5L));
                    var restore=context.getBean(NotificationExecutionContextPort.class);
                    var actual=restore.restore(jobs);
                    assertThat(actual.appId()).isEqualTo(11L);assertThat(actual.tenantContext().tenantType()).isEqualTo("BUSINESS");
                    assertThat(actual.actor().actorId()).isNull();assertThat(actual.executionReference()).isEqualTo("async-job:99");
                    when(jobs.sourceAppId()).thenReturn(12L);
                    assertThatThrownBy(() -> restore.restore(jobs)).hasMessageContaining("SCOPE_UNAVAILABLE");
                    when(jobs.sourceAppId()).thenReturn(11L);when(jobs.tenantId()).thenReturn(8L);
                    assertThatThrownBy(() -> restore.restore(jobs)).hasMessageContaining("SCOPE_UNAVAILABLE");
                });
    }
}
