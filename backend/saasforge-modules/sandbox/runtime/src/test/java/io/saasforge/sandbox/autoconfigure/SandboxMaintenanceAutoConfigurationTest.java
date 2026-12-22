package io.saasforge.sandbox.autoconfigure;

import io.saasforge.sandbox.application.reconcile.SandboxExpiryReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxOperationReconciler;
import io.saasforge.sandbox.application.reconcile.SandboxPhysicalSessionReconciler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxMaintenanceAutoConfigurationTest {
    private final SandboxExpiryReconciler expiry = mock(SandboxExpiryReconciler.class);
    private final SandboxOperationReconciler operations = mock(SandboxOperationReconciler.class);
    private final SandboxPhysicalSessionReconciler physicalSessions = mock(SandboxPhysicalSessionReconciler.class);

    @Test
    void registersAndRunsAllMaintenancePathsEvenIfOneFails() {
        context().withPropertyValues("saasforge.sandbox.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(SandboxMaintenance.class);
            when(expiry.runOnce(50)).thenThrow(new IllegalStateException("fixture"));
            context.getBean(SandboxMaintenance.class).runOnce();
            verify(physicalSessions).runOnce(50);
            verify(operations).runOnce(50);
        });
    }

    @Test
    void respectsExplicitDisable() {
        context().withPropertyValues("saasforge.sandbox.enabled=true", "saasforge.sandbox.maintenance.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SandboxMaintenance.class));
    }

    private ApplicationContextRunner context() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SandboxMaintenanceAutoConfiguration.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(SandboxExpiryReconciler.class, () -> expiry)
                .withBean(SandboxOperationReconciler.class, () -> operations)
                .withBean(SandboxPhysicalSessionReconciler.class, () -> physicalSessions);
    }
}
