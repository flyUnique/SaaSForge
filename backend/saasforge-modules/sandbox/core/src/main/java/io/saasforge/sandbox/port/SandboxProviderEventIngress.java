package io.saasforge.sandbox.port;

public interface SandboxProviderEventIngress {

    SandboxProviderEventAcceptance accept(SandboxProviderEventEnvelope event);
}
