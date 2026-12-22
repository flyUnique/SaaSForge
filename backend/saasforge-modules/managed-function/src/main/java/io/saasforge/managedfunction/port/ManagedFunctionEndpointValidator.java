package io.saasforge.managedfunction.port;

import java.net.URI;

@FunctionalInterface
public interface ManagedFunctionEndpointValidator {

    void validate(URI endpoint);
}
