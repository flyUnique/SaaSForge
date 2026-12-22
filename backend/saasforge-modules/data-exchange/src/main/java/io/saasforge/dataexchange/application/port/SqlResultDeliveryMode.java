package io.saasforge.dataexchange.application.port;

/** Whether a result must be complete before delivery or may be written to a temporary export. */
public enum SqlResultDeliveryMode {
    BUFFERED,
    STREAMING
}
