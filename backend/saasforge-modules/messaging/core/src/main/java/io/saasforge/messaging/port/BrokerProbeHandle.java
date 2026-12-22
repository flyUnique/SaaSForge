package io.saasforge.messaging.port;

/** A prepared read-only inspection. The owning registry retains this handle before starting it. */
public interface BrokerProbeHandle extends AutoCloseable {
    void check();
    @Override void close();
}
