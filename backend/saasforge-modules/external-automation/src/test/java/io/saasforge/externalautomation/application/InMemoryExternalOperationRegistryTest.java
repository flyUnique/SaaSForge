package io.saasforge.externalautomation.application;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryExternalOperationRegistryTest {

    @Test
    void defaultRegistryDoesNotRegisterExampleOperations() {
        ExternalOperationRegistry registry = new InMemoryExternalOperationRegistry();

        assertThat(registry.find("mock", "account.verify", "v1")).isEmpty();
        assertThat(registry.find("mock", "collection.read", "v1")).isEmpty();
    }

    @Test
    void resolvesOnlyExplicitlyRegisteredExactOperationVersions() {
        ExternalOperationDefinition operation = new ExternalOperationDefinition(
                "registered-site", "read", "v2", "REGISTERED_OPERATION", false, false, 20, 1);
        ExternalOperationRegistry registry = new InMemoryExternalOperationRegistry(List.of(operation));

        assertThat(registry.find("registered-site", "read", "v2")).contains(operation);
        assertThat(registry.find("registered-site", "read", "v1")).isEmpty();
        assertThat(registry.find("other-site", "read", "v2")).isEmpty();
    }
}
