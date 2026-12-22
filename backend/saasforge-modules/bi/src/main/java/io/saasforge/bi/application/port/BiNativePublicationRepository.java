package io.saasforge.bi.application.port;

import io.saasforge.bi.application.release.BiNativePublication;
import io.saasforge.bi.application.release.BiNativeWithdrawal;
import io.saasforge.bi.application.release.BiPublicationKind;

import java.util.Optional;

public interface BiNativePublicationRepository {
    void record(BiNativePublication publication);
    Optional<BiNativePublication> find(Long appId, BiPublicationKind kind, Long versionId);
    void recordWithdrawal(BiNativeWithdrawal withdrawal);
}
