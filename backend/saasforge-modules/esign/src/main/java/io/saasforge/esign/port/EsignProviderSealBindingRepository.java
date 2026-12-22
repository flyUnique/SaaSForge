package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSealBinding;

import java.util.List;
import java.util.Optional;

public interface EsignProviderSealBindingRepository {

    Optional<EsignProviderSealBinding> findById(Long appId, Long bindingId);

    Optional<EsignProviderSealBinding> findActive(Long appId, EsignProvider provider, Long sealProfileId);

    List<EsignProviderSealBinding> findAll(Long appId, EsignProvider provider);

    void insert(EsignProviderSealBinding binding);

    boolean update(EsignProviderSealBinding binding, long expectedVersionNo);
}
