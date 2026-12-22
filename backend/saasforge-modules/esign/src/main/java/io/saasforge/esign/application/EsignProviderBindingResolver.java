package io.saasforge.esign.application;

import io.saasforge.error.ErrorType;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;
import io.saasforge.esign.domain.EsignResolvedProviderBinding;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;

import java.util.Objects;

public final class EsignProviderBindingResolver {

    private final EsignProviderSubjectBindingRepository subjectRepository;
    private final EsignProviderSealBindingRepository sealRepository;

    public EsignProviderBindingResolver(
            EsignProviderSubjectBindingRepository subjectRepository,
            EsignProviderSealBindingRepository sealRepository
    ) {
        this.subjectRepository = Objects.requireNonNull(subjectRepository, "subjectRepository must not be null");
        this.sealRepository = Objects.requireNonNull(sealRepository, "sealRepository must not be null");
    }

    public EsignResolvedProviderBinding resolve(
            Long appId,
            EsignProvider provider,
            EsignSubjectRef accountSubjectRef,
            EsignSubjectRef organizationSubjectRef,
            EsignSubjectRef sealSubjectRef
    ) {
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(provider, "provider must not be null");
        validateRefType(accountSubjectRef, EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "accountSubjectRef");
        validateRefType(
                organizationSubjectRef,
                EsignSubjectRefType.CONTRACT_SIGNING_ENTITY,
                "organizationSubjectRef"
        );
        validateRefType(sealSubjectRef, EsignSubjectRefType.CONTRACT_SEAL_PROFILE, "sealSubjectRef");

        String providerAccountId = accountSubjectRef == null ? null : subjectRepository.findActive(
                        appId, provider, EsignProviderSubjectType.SIGNER_PROFILE, accountSubjectRef.id())
                .map(EsignProviderSubjectBinding::providerAccountId)
                .orElseThrow(() -> unavailable("account"));
        String providerOrganizationId = organizationSubjectRef == null ? null : subjectRepository.findActive(
                        appId, provider, EsignProviderSubjectType.SIGNING_ENTITY, organizationSubjectRef.id())
                .map(EsignProviderSubjectBinding::providerOrganizationId)
                .orElseThrow(() -> unavailable("organization"));
        String providerSealId = sealSubjectRef == null ? null : sealRepository.findActive(
                        appId, provider, parsePositiveLong(sealSubjectRef.id(), "sealSubjectRef"))
                .map(EsignProviderSealBinding::providerSealId)
                .orElseThrow(() -> unavailable("seal"));
        return new EsignResolvedProviderBinding(providerAccountId, providerOrganizationId, providerSealId);
    }

    private static void validateRefType(EsignSubjectRef ref, EsignSubjectRefType expected, String name) {
        if (ref != null && ref.type() != expected) {
            throw new IllegalArgumentException(name + " must have type " + expected);
        }
    }

    private static Long parsePositiveLong(String value, String name) {
        try {
            long parsed = Long.parseLong(value);
            if (parsed <= 0) {
                throw new NumberFormatException("not positive");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(name + " id must be a positive long", ex);
        }
    }

    private static EsignException unavailable(String bindingType) {
        return new EsignException(
                ErrorType.BUSINESS,
                "ESIGN_PROVIDER_BINDING_UNAVAILABLE",
                "provider " + bindingType + " binding is unavailable"
        );
    }
}
