package io.saasforge.sandbox.conformance;

import io.saasforge.sandbox.provider.SandboxProviderBinding;
import org.junit.jupiter.api.Test;

class SandboxProviderConformanceSuiteTest extends SandboxProviderConformanceSuite {

    @Test
    void fakeProviderSatisfiesTheCompleteBaseline() {
        verifyCompleteBaseline();
    }

    @Override
    protected SandboxProviderBinding provider() {
        return FakeSandboxProvider.completeBinding("fake-sandbox", "v1");
    }
}
