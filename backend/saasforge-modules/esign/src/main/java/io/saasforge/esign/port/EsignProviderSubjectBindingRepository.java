package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;

import java.util.List;
import java.util.Optional;

public interface EsignProviderSubjectBindingRepository {

    Optional<EsignProviderSubjectBinding> findById(Long appId, Long bindingId);

    Optional<EsignProviderSubjectBinding> findActive(
            Long appId,
            EsignProvider provider,
            EsignProviderSubjectType subjectType,
            String subjectId
    );

    List<EsignProviderSubjectBinding> findAll(Long appId, EsignProvider provider);

    void insert(EsignProviderSubjectBinding binding);

    boolean update(EsignProviderSubjectBinding binding, long expectedVersionNo);
}
