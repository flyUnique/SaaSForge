package io.saasforge.sandbox.application;

import io.saasforge.sandbox.port.SandboxProviderEventAcceptance;
import io.saasforge.sandbox.port.SandboxProviderEventEnvelope;
import io.saasforge.sandbox.port.SandboxProviderEventIngress;

import java.util.Objects;

public final class SandboxProviderEventApplicationService implements SandboxProviderEventIngress {

    private final SandboxProviderEventIngress delegate;

    public SandboxProviderEventApplicationService(SandboxProviderEventIngress delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    @Override
    public SandboxProviderEventAcceptance accept(SandboxProviderEventEnvelope event) {
        return delegate.accept(event);
    }
}
