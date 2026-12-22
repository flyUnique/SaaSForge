package io.saasforge.esign.application;

import io.saasforge.esign.application.command.EsignProviderReadinessCommand;
import io.saasforge.esign.application.command.UpsertEsignSealBindingCommand;
import io.saasforge.esign.application.command.UpsertEsignSubjectBindingCommand;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.esign.port.EsignBindingSubjectResolverPort;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class EsignProviderBindingApplicationService {

    private static final String MANAGE_PERMISSION = "esign:provider-binding:manage";

    private final EsignProviderSubjectBindingRepository subjectRepository;
    private final EsignProviderSealBindingRepository sealRepository;
    private final EsignBindingSubjectResolverPort subjectResolver;
    private final EsignProviderBindingResolver bindingResolver;
    private final Supplier<Long> idGenerator;
    private final Clock clock;

    public EsignProviderBindingApplicationService(
            EsignProviderSubjectBindingRepository subjectRepository,
            EsignProviderSealBindingRepository sealRepository,
            EsignBindingSubjectResolverPort subjectResolver,
            Supplier<Long> idGenerator,
            Clock clock
    ) {
        this.subjectRepository = Objects.requireNonNull(subjectRepository, "subjectRepository must not be null");
        this.sealRepository = Objects.requireNonNull(sealRepository, "sealRepository must not be null");
        this.subjectResolver = Objects.requireNonNull(subjectResolver, "subjectResolver must not be null");
        this.bindingResolver = new EsignProviderBindingResolver(subjectRepository, sealRepository);
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public EsignProviderSubjectBinding upsertSubjectBinding(
            SecurityContext context,
            UpsertEsignSubjectBindingCommand command
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        UpsertEsignSubjectBindingCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        EsignSubjectRefType refType = subjectRefType(requiredCommand.subjectType());
        Instant now = clock.instant();
        EsignProviderSubjectBinding binding;
        if (requiredCommand.bindingId() == null) {
            requireSubject(requiredContext.appId(), refType, requiredCommand.subjectId());
            if (subjectRepository.findActive(
                    requiredContext.appId(), requiredCommand.provider(), requiredCommand.subjectType(),
                    requiredCommand.subjectId()).isPresent()) {
                throw EsignException.providerBindingConflict("active provider binding already exists");
            }
            binding = EsignProviderSubjectBinding.create(
                    nextId(), requiredContext.appId(), requiredCommand.provider(), requiredCommand.subjectType(),
                    requiredCommand.subjectId(), requiredCommand.providerAccountId(),
                    requiredCommand.providerOrganizationId(), requiredCommand.status(), now
            );
            subjectRepository.insert(binding);
        } else {
            EsignProviderSubjectBinding current = subjectRepository.findById(
                    requiredContext.appId(), requiredCommand.bindingId()).orElseThrow(EsignException::providerBindingNotFound);
            requireVersion(current.versionNo(), requiredCommand.versionNo());
            requireSameSubject(current, requiredCommand);
            requireSubject(requiredContext.appId(), refType, requiredCommand.subjectId());
            binding = current.update(
                    requiredCommand.providerAccountId() == null
                            ? current.providerAccountId()
                            : requiredCommand.providerAccountId(),
                    requiredCommand.providerOrganizationId() == null
                            ? current.providerOrganizationId()
                            : requiredCommand.providerOrganizationId(),
                    requiredCommand.status(), now
            );
            updateOrThrow(subjectRepository.update(binding, requiredCommand.versionNo()));
        }
        return binding;
    }

    @Transactional
    public EsignProviderSealBinding upsertSealBinding(
            SecurityContext context,
            UpsertEsignSealBindingCommand command
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        UpsertEsignSealBindingCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        String subjectId = requiredCommand.sealProfileId().toString();
        Instant now = clock.instant();
        EsignProviderSealBinding binding;
        if (requiredCommand.bindingId() == null) {
            requireSubject(requiredContext.appId(), EsignSubjectRefType.CONTRACT_SEAL_PROFILE, subjectId);
            if (sealRepository.findActive(
                    requiredContext.appId(), requiredCommand.provider(), requiredCommand.sealProfileId()).isPresent()) {
                throw EsignException.providerBindingConflict("active provider seal binding already exists");
            }
            binding = EsignProviderSealBinding.create(
                    nextId(), requiredContext.appId(), requiredCommand.provider(), requiredCommand.sealProfileId(),
                    requiredCommand.providerSealId(), requiredCommand.status(), now
            );
            sealRepository.insert(binding);
        } else {
            EsignProviderSealBinding current = sealRepository.findById(
                    requiredContext.appId(), requiredCommand.bindingId()).orElseThrow(EsignException::providerBindingNotFound);
            requireVersion(current.versionNo(), requiredCommand.versionNo());
            if (current.provider() != requiredCommand.provider()
                    || !current.sealProfileId().equals(requiredCommand.sealProfileId())) {
                throw EsignException.providerBindingInvalid("provider seal binding subject cannot be changed");
            }
            requireSubject(requiredContext.appId(), EsignSubjectRefType.CONTRACT_SEAL_PROFILE, subjectId);
            binding = current.update(
                    requiredCommand.providerSealId() == null
                            ? current.providerSealId()
                            : requiredCommand.providerSealId(),
                    requiredCommand.status(),
                    now
            );
            updateOrThrow(sealRepository.update(binding, requiredCommand.versionNo()));
        }
        return binding;
    }

    @Transactional(readOnly = true)
    public EsignProviderReadiness checkReadiness(
            SecurityContext context,
            EsignProviderReadinessCommand command
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        EsignProviderReadinessCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        List<EsignProviderReadiness.Error> errors = new ArrayList<>();
        checkSlot(requiredContext.appId(), requiredCommand.provider(), "account", requiredCommand.accountSubjectRef(),
                errors);
        checkSlot(requiredContext.appId(), requiredCommand.provider(), "organization",
                requiredCommand.organizationSubjectRef(), errors);
        checkSlot(requiredContext.appId(), requiredCommand.provider(), "seal", requiredCommand.sealSubjectRef(),
                errors);
        return new EsignProviderReadiness(errors.isEmpty(), errors);
    }

    @Transactional(readOnly = true)
    public EsignProviderBindingCatalog listBindings(SecurityContext context, EsignProvider provider) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        EsignProvider requiredProvider = Objects.requireNonNull(provider, "provider must not be null");
        return EsignProviderBindingCatalog.from(
                subjectRepository.findAll(requiredContext.appId(), requiredProvider),
                sealRepository.findAll(requiredContext.appId(), requiredProvider),
                requiredContext.hasPermission(MANAGE_PERMISSION)
        );
    }

    private void checkSlot(
            Long appId,
            EsignProvider provider,
            String slot,
            EsignSubjectRef ref,
            List<EsignProviderReadiness.Error> errors
    ) {
        if (ref == null) {
            return;
        }
        try {
            switch (slot) {
                case "account" -> bindingResolver.resolve(appId, provider, ref, null, null);
                case "organization" -> bindingResolver.resolve(appId, provider, null, ref, null);
                case "seal" -> bindingResolver.resolve(appId, provider, null, null, ref);
                default -> throw new IllegalArgumentException("unknown binding slot " + slot);
            }
        } catch (EsignException ex) {
            errors.add(new EsignProviderReadiness.Error(slot, ref, ex.getMessage()));
        }
    }

    private void requireSubject(Long appId, EsignSubjectRefType type, String subjectId) {
        if (!subjectResolver.exists(appId, type, subjectId)) {
            throw EsignException.providerBindingInvalid("binding subject does not exist in current App");
        }
    }

    private static EsignSubjectRefType subjectRefType(EsignProviderSubjectType type) {
        return switch (type) {
            case SIGNING_ENTITY -> EsignSubjectRefType.CONTRACT_SIGNING_ENTITY;
            case SIGNER_PROFILE -> EsignSubjectRefType.CONTRACT_SIGNER_PROFILE;
        };
    }

    private static void requireSameSubject(
            EsignProviderSubjectBinding current,
            UpsertEsignSubjectBindingCommand command
    ) {
        if (current.provider() != command.provider()
                || current.subjectType() != command.subjectType()
                || !current.subjectId().equals(command.subjectId())) {
            throw EsignException.providerBindingInvalid("provider binding subject cannot be changed");
        }
    }

    private static void requireVersion(long current, Long expected) {
        if (expected == null || current != expected) {
            throw EsignException.providerBindingConflict("provider binding version conflict");
        }
    }

    private static void updateOrThrow(boolean updated) {
        if (!updated) {
            throw EsignException.providerBindingConflict("provider binding version conflict");
        }
    }

    private Long nextId() {
        Long id = idGenerator.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("generated provider binding id must be positive");
        }
        return id;
    }

    private static String maskReference(String value) {
        if (value == null || value.length() <= 4) {
            return "****";
        }
        return "****" + value.substring(value.length() - 4);
    }
}
