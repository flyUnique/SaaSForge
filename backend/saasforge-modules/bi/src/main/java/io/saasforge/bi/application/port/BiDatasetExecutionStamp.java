package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.version.BiContractSupport;

public record BiDatasetExecutionStamp(String digest) {

    public BiDatasetExecutionStamp {
        BiContractSupport.requireDigest(digest, "digest");
    }
}
