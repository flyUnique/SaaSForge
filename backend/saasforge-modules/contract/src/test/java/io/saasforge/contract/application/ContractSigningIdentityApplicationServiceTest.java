package io.saasforge.contract.application;

import io.saasforge.contract.application.command.AuthorizeSignerCommand;
import io.saasforge.contract.application.command.CreateSealProfileCommand;
import io.saasforge.contract.application.command.CreateSignerProfileCommand;
import io.saasforge.contract.application.command.CreateSigningEntityCommand;
import io.saasforge.contract.application.command.UpdateSigningEntityCommand;
import io.saasforge.contract.application.command.UpdateSignerProfileCommand;
import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractSigningIdentityApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private final EntityRepository entities = new EntityRepository();
    private final SignerRepository signers = new SignerRepository();
    private final AuthorizationRepository authorizations = new AuthorizationRepository();
    private final SealRepository seals = new SealRepository();
    private final AtomicLong ids = new AtomicLong(1100L);

    private ContractSigningIdentityApplicationService service;

    @BeforeEach
    void setUp() {
        service = new ContractSigningIdentityApplicationService(
                entities,
                signers,
                authorizations,
                seals,

               ids::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void createsSignerAndAuthorizesItForTwoEntitiesWithoutDuplicatingProfile() {
        ContractSigningEntity firstEntity = service.createEntity(context(1L), entityCommand("ENTITY_A"));
        ContractSigningEntity secondEntity = service.createEntity(context(1L), entityCommand("ENTITY_B"));
        ContractSignerProfile signer = service.createSigner(
                context(1L),
                new CreateSignerProfileCommand("OPS_ALICE", "Alice", "85290000000", "alice@example.com")
        );

        ContractSigningAuthorization first = service.authorize(
                context(1L),
                new AuthorizeSignerCommand(
                        firstEntity.id(),
                        signer.id(),
                        ContractSigningCapacity.OPERATOR,
                        NOW,
                        NOW.plusSeconds(3600)
                )
        );
        ContractSigningAuthorization second = service.authorize(
                context(1L),
                new AuthorizeSignerCommand(
                        secondEntity.id(),
                        signer.id(),
                        ContractSigningCapacity.AUTHORIZED_REPRESENTATIVE,
                        NOW,
                        NOW.plusSeconds(3600)
                )
        );

        assertThat(signers.values).hasSize(1);
        assertThat(authorizations.findById(1L, first.id())).isPresent();
        assertThat(authorizations.findById(1L, second.id())).isPresent();
    }

    @Test
    void rejectsOverlappingAuthorizationForTheSameEntitySignerAndCapacity() {
        ContractSigningEntity entity = service.createEntity(context(1L), entityCommand("ENTITY_A"));
        ContractSignerProfile signer = service.createSigner(
                context(1L),
                new CreateSignerProfileCommand("OPS_ALICE", "Alice", null, null)
        );
        service.authorize(
                context(1L),
                new AuthorizeSignerCommand(
                        entity.id(),
                        signer.id(),
                        ContractSigningCapacity.OPERATOR,
                        NOW,
                        NOW.plusSeconds(3600)
                )
        );

        assertThatThrownBy(() -> service.authorize(
                context(1L),
                new AuthorizeSignerCommand(
                        entity.id(),
                        signer.id(),
                        ContractSigningCapacity.OPERATOR,
                        NOW.plusSeconds(1800),
                        NOW.plusSeconds(7200)
                )
        )).isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGNING_AUTHORIZATION_OVERLAP");
    }

    @Test
    void rejectsCrossAppReferencesAndDuplicateCodes() {
        ContractSigningEntity appTwoEntity = service.createEntity(context(2L), entityCommand("ENTITY_A"));
        ContractSignerProfile appOneSigner = service.createSigner(
                context(1L),
                new CreateSignerProfileCommand("OPS_ALICE", "Alice", null, null)
        );

        assertThatThrownBy(() -> service.authorize(
                context(1L),
                new AuthorizeSignerCommand(
                        appTwoEntity.id(),
                        appOneSigner.id(),
                        ContractSigningCapacity.OPERATOR,
                        null,
                        null
                )
        )).isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGNING_IDENTITY_NOT_FOUND");
        assertThatThrownBy(() -> service.createEntity(context(2L), entityCommand(" entity_a ")))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGNING_IDENTITY_CONFLICT");
    }

    @Test
    void optimisticLockFailurePreservesStoredSigningIdentity() {
        ContractSigningEntity entity = service.createEntity(context(1L), entityCommand("ENTITY_A"));
        entities.failNextUpdate = true;

        assertThatThrownBy(() -> service.updateEntity(
                context(1L),
                new UpdateSigningEntityCommand(
                        entity.id(),
                        "ENTITY_A",
                        "Updated Name",
                        "CR-2",
                        "HK",
                        "Wan Chai",
                        entity.versionNo()
                )
        )).isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGNING_IDENTITY_VERSION_CONFLICT");
    }

    @Test
    void maskedSensitiveFieldsArePreservedWhenManagementUpdatesOmitThem() {
        ContractSigningEntity entity = service.createEntity(
                context(1L), new CreateSigningEntityCommand(
                        "ENTITY_A", "Entity A", "CR-SECRET", "HK", "Central"
                )
        );
        ContractSignerProfile signer = service.createSigner(
                context(1L), new CreateSignerProfileCommand(
                        "OPS_ALICE", "Alice", "85290000000", "alice@example.com"
                )
        );

        ContractSigningEntity updatedEntity = service.updateEntity(context(1L), new UpdateSigningEntityCommand(
                entity.id(), entity.entityCode(), "Entity A Limited", null, "HK", null, entity.versionNo()
        ));
        ContractSignerProfile updatedSigner = service.updateSigner(context(1L), new UpdateSignerProfileCommand(
                signer.id(), signer.signerCode(), "Alice Chan", null, null, signer.versionNo()
        ));

        assertThat(updatedEntity.registrationNo()).isEqualTo("CR-SECRET");
        assertThat(updatedEntity.registeredAddress()).isEqualTo("Central");
        assertThat(updatedSigner.mobile()).isEqualTo("85290000000");
        assertThat(updatedSigner.email()).isEqualTo("alice@example.com");
    }

    @Test
    void catalogMasksSensitiveValues() {
        ContractSigningEntity entity = service.createEntity(
                context(1L),
                new CreateSigningEntityCommand(
                        "SAASFORGE_HK",
                        "Platform Console Limited",
                        "CR-1001",
                        "HK",
                        "Central, Hong Kong"
                )
        );
        ContractSignerProfile signer = service.createSigner(
                context(1L),
                new CreateSignerProfileCommand("OPS_ALICE", "Alice", "85290000000", "alice@example.com")
        );
        service.createSeal(
                context(1L),
                new CreateSealProfileCommand(entity.id(), "COMPANY_SEAL", "Company Seal", "COMPANY_SEAL")
        );

        ContractSigningIdentityCatalog catalog = service.listCatalog(context(1L), false);

        assertThat(catalog.entities().getFirst().registrationNoMasked()).isNotEqualTo("CR-1001");
        assertThat(catalog.entities().getFirst().registeredAddressMasked()).isNotEqualTo("Central, Hong Kong");
        assertThat(catalog.signers().getFirst().mobileMasked()).isEqualTo("852****0000");
        assertThat(catalog.signers().getFirst().emailMasked()).isEqualTo("a***@example.com");
        assertThat(signer.mobile()).isEqualTo("85290000000");
    }

    @Test
    void disablingReferencedEntityPreservesItsAuthorizationHistory() {
        ContractSigningEntity entity = service.createEntity(context(1L), entityCommand("ENTITY_A"));
        ContractSignerProfile signer = service.createSigner(
                context(1L),
                new CreateSignerProfileCommand("OPS_ALICE", "Alice", null, null)
        );
        ContractSigningAuthorization authorization = service.authorize(
                context(1L),
                new AuthorizeSignerCommand(
                        entity.id(), signer.id(), ContractSigningCapacity.OPERATOR, null, null
                )
        );

        service.disableEntity(context(1L), entity.id(), entity.versionNo());

        assertThat(entities.findById(1L, entity.id()).orElseThrow().status().name()).isEqualTo("DISABLED");
        assertThat(authorizations.findById(1L, authorization.id())).isPresent();
    }

    private static CreateSigningEntityCommand entityCommand(String code) {
        return new CreateSigningEntityCommand(code, code + " Name", null, "HK", null);
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0),
                new AppContext(appId, "app-" + appId, "App " + appId, 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"),
                Set.of("contract:signing-identity:manage"),
                List.of(),
                "trace-contract-1"
        );
    }

    private static final class EntityRepository implements ContractSigningEntityRepository {
        private final Map<String, ContractSigningEntity> values = new LinkedHashMap<>();
        private boolean failNextUpdate;

        @Override
        public Optional<ContractSigningEntity> findById(Long appId, Long entityId) {
            return Optional.ofNullable(values.get(key(appId, entityId)));
        }

        @Override
        public Optional<ContractSigningEntity> findByCode(Long appId, String entityCode) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.entityCode().equals(entityCode))
                    .findFirst();
        }

        @Override
        public List<ContractSigningEntity> findAll(Long appId, boolean includeDisabled) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> includeDisabled || value.status().name().equals("ACTIVE"))
                    .toList();
        }

        @Override
        public void insert(ContractSigningEntity entity) {
            values.put(key(entity.appId(), entity.id()), entity);
        }

        @Override
        public boolean update(ContractSigningEntity entity, long expectedVersionNo) {
            if (failNextUpdate) {
                failNextUpdate = false;
                return false;
            }
            ContractSigningEntity current = values.get(key(entity.appId(), entity.id()));
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.put(key(entity.appId(), entity.id()), entity);
            return true;
        }
    }

    private static final class SignerRepository implements ContractSignerProfileRepository {
        private final Map<String, ContractSignerProfile> values = new LinkedHashMap<>();

        @Override
        public Optional<ContractSignerProfile> findById(Long appId, Long signerProfileId) {
            return Optional.ofNullable(values.get(key(appId, signerProfileId)));
        }

        @Override
        public Optional<ContractSignerProfile> findByCode(Long appId, String signerCode) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.signerCode().equals(signerCode))
                    .findFirst();
        }

        @Override
        public List<ContractSignerProfile> findAll(Long appId, boolean includeDisabled) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> includeDisabled || value.status().name().equals("ACTIVE"))
                    .toList();
        }

        @Override
        public void insert(ContractSignerProfile profile) {
            values.put(key(profile.appId(), profile.id()), profile);
        }

        @Override
        public boolean update(ContractSignerProfile profile, long expectedVersionNo) {
            ContractSignerProfile current = values.get(key(profile.appId(), profile.id()));
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.put(key(profile.appId(), profile.id()), profile);
            return true;
        }
    }

    private static final class AuthorizationRepository implements ContractSigningAuthorizationRepository {
        private final Map<String, ContractSigningAuthorization> values = new LinkedHashMap<>();

        @Override
        public Optional<ContractSigningAuthorization> findById(Long appId, Long authorizationId) {
            return Optional.ofNullable(values.get(key(appId, authorizationId)));
        }

        @Override
        public List<ContractSigningAuthorization> findByEntityAndSigner(
                Long appId,
                Long signingEntityId,
                Long signerProfileId
        ) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> value.signingEntityId().equals(signingEntityId))
                    .filter(value -> value.signerProfileId().equals(signerProfileId))
                    .toList();
        }

        @Override
        public List<ContractSigningAuthorization> findAll(Long appId, boolean includeDisabled) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> includeDisabled || value.authorizationStatus().name().equals("ACTIVE"))
                    .toList();
        }

        @Override
        public void insert(ContractSigningAuthorization authorization) {
            values.put(key(authorization.appId(), authorization.id()), authorization);
        }

        @Override
        public boolean update(ContractSigningAuthorization authorization, long expectedVersionNo) {
            ContractSigningAuthorization current = values.get(key(authorization.appId(), authorization.id()));
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.put(key(authorization.appId(), authorization.id()), authorization);
            return true;
        }
    }

    private static final class SealRepository implements ContractSealProfileRepository {
        private final Map<String, ContractSealProfile> values = new LinkedHashMap<>();

        @Override
        public Optional<ContractSealProfile> findById(Long appId, Long sealProfileId) {
            return Optional.ofNullable(values.get(key(appId, sealProfileId)));
        }

        @Override
        public Optional<ContractSealProfile> findByEntityAndCode(
                Long appId,
                Long signingEntityId,
                String sealCode
        ) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> value.signingEntityId().equals(signingEntityId))
                    .filter(value -> value.sealCode().equals(sealCode))
                    .findFirst();
        }

        @Override
        public List<ContractSealProfile> findAll(Long appId, boolean includeDisabled) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId))
                    .filter(value -> includeDisabled || value.status().name().equals("ACTIVE"))
                    .toList();
        }

        @Override
        public void insert(ContractSealProfile profile) {
            values.put(key(profile.appId(), profile.id()), profile);
        }

        @Override
        public boolean update(ContractSealProfile profile, long expectedVersionNo) {
            ContractSealProfile current = values.get(key(profile.appId(), profile.id()));
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.put(key(profile.appId(), profile.id()), profile);
            return true;
        }
    }

    private static String key(Long appId, Long id) {
        return appId + ":" + id;
    }
}
