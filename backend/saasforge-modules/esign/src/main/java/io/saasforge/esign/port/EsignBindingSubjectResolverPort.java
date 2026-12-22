package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignSubjectRefType;

public interface EsignBindingSubjectResolverPort {

    boolean exists(Long appId, EsignSubjectRefType type, String subjectId);
}
