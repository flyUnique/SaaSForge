package io.saasforge.bi.application.common;

public final class BiRepositoryTransactionRequiredException extends IllegalStateException {

    public BiRepositoryTransactionRequiredException() {
        super("BI repository lock requires an active transaction");
    }
}
