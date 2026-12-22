package io.saasforge.sandbox.e2b;

import java.time.Instant;

public interface E2bEnvdRestClient {

    byte[] read(E2bConnectRpcTransport.Endpoint endpoint, String path, Instant deadline);

    void write(E2bConnectRpcTransport.Endpoint endpoint, String path, byte[] bytes, Instant deadline);

    boolean health(E2bConnectRpcTransport.Endpoint endpoint, Instant deadline);
}
