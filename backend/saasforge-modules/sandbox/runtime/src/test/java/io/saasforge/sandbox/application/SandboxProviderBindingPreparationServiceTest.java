package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;

import org.junit.jupiter.api.Test;

import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.SCOPE;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.digest;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.gatewayFixture;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.preparedBinding;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.unpreparedRequestedInstance;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.inFlightOperation;
import static org.assertj.core.api.Assertions.assertThat;

class SandboxProviderBindingPreparationServiceTest {

    @Test
    void prepareOnceStoresProtectedBindingAndReusesItOnRetry() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = unpreparedRequestedInstance();
        SandboxOperation operation = inFlightOperation(SandboxOperationType.SANDBOX_CREATE);
        fixture.instances.insert(instance);
        fixture.operations.insert(operation, "{}");
        SandboxApplicationTestFixtures.TestSandboxProvider provider =
                new SandboxApplicationTestFixtures.TestSandboxProvider(preparedBinding(digest('d'), "scope-tag-1"));
        SandboxProviderBindingPreparationService service = fixture.bindingPreparationService(provider);

        SandboxProtectedProviderBinding first = service.prepareOnce(SCOPE, instance.id(), operation.id(), 0L);
        SandboxProtectedProviderBinding second = service.prepareOnce(SCOPE, instance.id(), operation.id(), 1L);

        assertThat(first.digest()).isEqualTo(digest('d'));
        assertThat(second).isEqualTo(first);
        assertThat(provider.prepareCalls).isEqualTo(1);
        assertThat(fixture.bindingProtector.protectCalls).isEqualTo(1);
        assertThat(fixture.instances.instances.get(instance.id()).hasProtectedProviderBinding()).isTrue();
        assertThat(fixture.instances.instances.get(instance.id()).status()).isEqualTo(SandboxInstanceStatus.PROVISIONING);
    }
}
