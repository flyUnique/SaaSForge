package io.saasforge.esign.adapter.provider.esignbao;

import java.net.InetAddress;
import java.util.Objects;

/** The presigned transport retains native HTTPS/DNS and redirect rules independently of the OpenAPI signer. */
public final class EsignbaoPresignedTransfer {
    private final DefaultEsignbaoHttpClient.HostResolver resolver;
    private final DefaultEsignbaoHttpClient.TransferTransport transport;

    public EsignbaoPresignedTransfer() {
        this(InetAddress::getAllByName, new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport());
    }

    EsignbaoPresignedTransfer(DefaultEsignbaoHttpClient.HostResolver resolver,
            DefaultEsignbaoHttpClient.TransferTransport transport) {
        this.resolver = Objects.requireNonNull(resolver);
        this.transport = Objects.requireNonNull(transport);
    }

    DefaultEsignbaoHttpClient.HostResolver resolver() { return resolver; }
    DefaultEsignbaoHttpClient.TransferTransport transport() { return transport; }
}
