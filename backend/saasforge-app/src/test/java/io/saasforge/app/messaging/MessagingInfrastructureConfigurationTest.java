package io.saasforge.app.messaging;

import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Instant;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessagingInfrastructureConfigurationTest {
    private final IamTenantRepository tenants = mock(IamTenantRepository.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(MessagingInfrastructureConfiguration.class)
            .withBean(IamTenantRepository.class, () -> tenants);
    @Test void producerRoleDoesNotFabricateAPlatformIdentity() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MessagingNodeIdentity.class));
    }
    @Test void missingRegistryFailsClosed() {
        enabled().run(context -> assertThat(context).hasFailed());
    }
    @Test void consumerStartsWithDefaultGroupAndAutomaticNodeIdentity() {
        when(tenants.findById(1L)).thenReturn(Optional.of(tenant(IamTenantType.ADMIN, IamTenantStatus.ACTIVE)));
        var deployment = enabled().withPropertyValues("HOSTNAME=pod-a");
        deployment.run(first -> {
            assertThat(first).hasNotFailed().hasSingleBean(MessagingNodeIdentity.class);
            var node = first.getBean(MessagingNodeIdentity.class);
            assertThat(node.workerGroup()).isEqualTo("default");
            assertThat(node.nodeRef()).isEqualTo("pod-a-" + ProcessHandle.current().pid());
            deployment.run(second -> {
                assertThat(second).hasNotFailed();
                assertThat(second.getBean(MessagingNodeIdentity.class).bootRef()).isNotEqualTo(node.bootRef());
            });
        });
    }
    @Test void blankGroupAndAbsentHostnameStillAllowConsumerStartup() {
        when(tenants.findById(1L)).thenReturn(Optional.of(tenant(IamTenantType.ADMIN, IamTenantStatus.ACTIVE)));
        enabled().withPropertyValues("saasforge.messaging.consumer.worker-group=", "HOSTNAME=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var node = context.getBean(MessagingNodeIdentity.class);
                    assertThat(node.workerGroup()).isEqualTo("default");
                    assertThat(node.nodeRef()).endsWith("-" + ProcessHandle.current().pid());
                });
    }
    @Test void onlyAnActiveRegisteredAdminTenantCanObserveSubscriptions() {
        when(tenants.findById(1L)).thenReturn(Optional.of(tenant(IamTenantType.ORGANIZATION, IamTenantStatus.ACTIVE)));
        enabled().run(context -> assertThat(context).hasFailed());
        when(tenants.findById(1L)).thenReturn(Optional.of(tenant(IamTenantType.PLATFORM, IamTenantStatus.ACTIVE)));
        enabled().run(context -> assertThat(context).hasFailed());
        when(tenants.findById(1L)).thenReturn(Optional.of(tenant(IamTenantType.ADMIN, IamTenantStatus.DISABLED)));
        enabled().run(context -> assertThat(context).hasFailed());
        when(tenants.findById(1L)).thenReturn(Optional.of(tenant(IamTenantType.ADMIN, IamTenantStatus.ACTIVE)));
        enabled().withPropertyValues("saasforge.messaging.consumer.worker-group=workers", "HOSTNAME=pod-a")
                .run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MessagingNodeIdentity.class);
            var node = context.getBean(MessagingNodeIdentity.class);
            assertThat(node.tenantId()).isEqualTo(1L); assertThat(node.workerGroup()).isEqualTo("workers");
            assertThat(node.nodeRef()).isEqualTo("pod-a-" + ProcessHandle.current().pid()); assertThat(node.bootRef()).isNotBlank();
        });
    }
    private ApplicationContextRunner enabled() { return runner.withPropertyValues("saasforge.messaging.enabled=true", "saasforge.messaging.consumer.enabled=true"); }
    private IamTenant tenant(IamTenantType type, IamTenantStatus status) { return new IamTenant(1L, "platform", "Platform", type, status,
            IamTenantIsolationMode.SHARED_SCHEMA, Instant.EPOCH, Instant.EPOCH); }
}
