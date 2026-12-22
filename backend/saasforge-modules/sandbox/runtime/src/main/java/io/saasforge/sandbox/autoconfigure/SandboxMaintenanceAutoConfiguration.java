package io.saasforge.sandbox.autoconfigure;

import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.reconcile.SandboxExpiryReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxOperationReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxPhysicalSessionReconciler;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@AutoConfiguration(after = SandboxRuntimeAutoConfiguration.class)
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
@ConditionalOnBean({SandboxExpiryReconciler.class, SandboxOperationReconciler.class})
public class SandboxMaintenanceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public SandboxPhysicalSessionReconciler sandboxPhysicalSessionReconciler(
            SandboxInstanceRepository instances,
            SandboxGateway gateway,
            Clock clock,
            @Value("${saasforge.sandbox.maintenance.physical-renew-ahead:1h}") String renewAhead
    ) {
        return new SandboxPhysicalSessionReconciler(
                instances, gateway, clock, DurationStyle.detectAndParse(renewAhead));
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnProperty(prefix = "saasforge.sandbox.maintenance", name = "enabled", havingValue = "true", matchIfMissing = true)
    @ConditionalOnMissingBean
    public SandboxMaintenance sandboxMaintenance(
            SandboxExpiryReconciler expiry,
            SandboxOperationReconciler operations,
            SandboxPhysicalSessionReconciler physicalSessions,
            @Value("${saasforge.sandbox.maintenance.interval:30s}") String interval,
            @Value("${saasforge.sandbox.maintenance.batch-size:50}") int batchSize, Clock clock) {
        return new SandboxMaintenance(
                expiry, operations, physicalSessions, DurationStyle.detectAndParse(interval), batchSize, clock);
    }
}
