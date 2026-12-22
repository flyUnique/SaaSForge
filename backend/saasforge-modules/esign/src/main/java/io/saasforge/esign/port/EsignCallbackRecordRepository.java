package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignCallbackRecord;
import io.saasforge.esign.domain.EsignProvider;

import java.util.Optional;

public interface EsignCallbackRecordRepository {
    Optional<EsignCallbackRecord> findByProviderEventId(EsignProvider provider, String providerEventId);
    EsignCallbackRecord save(EsignCallbackRecord record);
    boolean insertIfAbsent(EsignCallbackRecord record);
}
