package io.saasforge.managedfunction.port;

public interface ManagedFunctionControlPlaneCredentialResolver {

    ManagedFunctionControlPlaneCredentials resolve(String credentialReference);
}
