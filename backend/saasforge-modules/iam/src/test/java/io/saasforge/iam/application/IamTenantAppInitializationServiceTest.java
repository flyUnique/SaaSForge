package io.saasforge.iam.application;


import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.core.access.IamRoleDataScopeGrant;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.initialization.CreateTenantAppInitializationTemplateCommand;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecution;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecutionStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationResult;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplate;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus;
import io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand;
import io.saasforge.iam.core.initialization.SubmitTenantAppInitializationCommand;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

class IamTenantAppInitializationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-27T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Long APP_ID = 10L;
    private static final Long TENANT_ID = 9001L;
    private static final Long OPERATOR_ID = 1001L;

    @Test
    void rejectsBothRoleTypeCollisionsBeforeWritingAnyAccessData() {
        for (var actual : List.of(IamUserType.INTERNAL, IamUserType.EXTERNAL)) {
            var expected = actual == IamUserType.INTERNAL ? IamUserType.EXTERNAL : IamUserType.INTERNAL;
            Fixture fixture = new Fixture();
            fixture.access.saveRole(new IamRole(TENANT_ID, 42L, "EXTERNAL", "Existing", actual,
                    IamRoleStatus.ACTIVE, null, NOW, NOW));
            fixture.publishChannelTemplate(expected);
            var execution = fixture.service.submitTenantAppInitialization(
                    new SubmitTenantAppInitializationCommand(adminContext(), TENANT_ID, APP_ID, "MANUAL"));
            assertThatThrownBy(() -> fixture.service.runInitialization(execution.executionId()))
                    .isInstanceOf(IamTenantAppInitializationException.class)
                    .hasMessageContaining("EXTERNAL").hasMessageContaining("INTERNAL")
                    .hasMessageContaining(execution.templateVersionId().toString());
            assertThat(fixture.access.dataScopes).isEmpty();
            assertThat(fixture.access.rolePermissionGrants).isEmpty();
            assertThat(fixture.access.roleDataScopeGrants).isEmpty();
            assertThat(fixture.service.findExecution(execution.executionId()).status())
                    .isEqualTo(IamTenantAppInitializationExecutionStatus.FAILED);
        }
    }

    @Test
    void rejectsAnExistingDifferentScopeForTheSameRoleResourceBeforeAddingAnything() {
        Fixture fixture = new Fixture();
        fixture.access.insertPermission(globalPermission(301L, "record:workbench:read"));
        fixture.access.insertPermission(globalPermission(302L, "order:order:read"));
        fixture.access.saveRole(new IamRole(TENANT_ID, 42L, "EXTERNAL", "Existing", IamUserType.EXTERNAL,
                IamRoleStatus.ACTIVE, null, NOW, NOW));
        fixture.access.saveDataScope(new IamDataScope(90L, TENANT_ID, "record:workbench", DataScopeType.SELF,
                null, null, "current"));
        fixture.access.roleDataScopeGrants.add(new IamRoleDataScopeGrant(TENANT_ID, 91L, 42L, 90L, NOW));
        fixture.publishDefaultChannelTemplate();
        var execution = fixture.service.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(adminContext(), TENANT_ID, APP_ID, "MANUAL"));
        assertThatThrownBy(() -> fixture.service.runInitialization(execution.executionId()))
                .isInstanceOf(IamTenantAppInitializationException.class)
                .hasMessageContaining("record:workbench").hasMessageContaining("EXTERNAL");
        assertThat(fixture.access.findRoleDataScopeIds(TENANT_ID, 42L)).containsExactly(90L);
        assertThat(fixture.access.dataScopes).hasSize(1);
        assertThat(fixture.access.rolePermissionGrants).isEmpty();
    }

    @Test
    void initializesTenantAppFromPublishedTemplateWithGlobalPermissions() {
        Fixture fixture = new Fixture();
        fixture.access.insertPermission(globalPermission(301L, "record:workbench:read"));
        fixture.access.insertPermission(globalPermission(302L, "order:order:read"));
        IamTenantAppInitializationTemplateVersion version = fixture.publishDefaultChannelTemplate();

        IamTenantAppInitializationExecution execution = fixture.service.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(adminContext(), TENANT_ID, APP_ID, "MANUAL")
        );

        IamTenantAppInitializationResult result = fixture.service.runInitialization(execution.executionId());

        assertThat(execution.templateVersionId()).isEqualTo(version.versionId());
        assertThat(result.status()).isEqualTo(IamTenantAppInitializationExecutionStatus.SUCCEEDED);
        assertThat(fixture.access.roles.values())
                .extracting(IamRole::tenantId, IamRole::roleCode, IamRole::roleName)
                .contains(tuple(TENANT_ID, "EXTERNAL", "外部成员"));
        assertThat(fixture.access.dataScopes.values())
                .extracting(IamDataScope::tenantId, IamDataScope::resourceCode, IamDataScope::scopeType)
                .contains(
                        tuple(TENANT_ID, "record:workbench", DataScopeType.ASSIGNED),
                        tuple(TENANT_ID, "order:order", DataScopeType.ASSIGNED)
                );
        assertThat(fixture.access.rolePermissionGrants)
                .extracting(IamRolePermissionGrant::tenantId, IamRolePermissionGrant::roleId, IamRolePermissionGrant::permissionId)
                .contains(
                        tuple(TENANT_ID, 10004L, 301L),
                        tuple(TENANT_ID, 10004L, 302L)
                );
        assertThat(fixture.access.roleDataScopeGrants)
                .extracting(IamRoleDataScopeGrant::tenantId, IamRoleDataScopeGrant::roleId, IamRoleDataScopeGrant::dataScopeId)
                .contains(
                        tuple(TENANT_ID, 10004L, 10005L),
                        tuple(TENANT_ID, 10004L, 10006L)
                );
        assertThat(fixture.repository.findExecutionById(execution.executionId()).orElseThrow().status())
                .isEqualTo(IamTenantAppInitializationExecutionStatus.SUCCEEDED);
    }

    @Test
    void rerunOnlyAddsMissingItemsAndDoesNotDuplicateExistingGrants() {
        Fixture fixture = new Fixture();
        fixture.access.insertPermission(globalPermission(301L, "record:workbench:read"));
        fixture.access.insertPermission(globalPermission(302L, "order:order:read"));
        fixture.publishDefaultChannelTemplate();
        IamTenantAppInitializationExecution execution = fixture.service.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(adminContext(), TENANT_ID, APP_ID, "MANUAL")
        );

        fixture.service.runInitialization(execution.executionId());
        fixture.service.runInitialization(execution.executionId());

        assertThat(fixture.access.roles).hasSize(1);
        assertThat(fixture.access.dataScopes).hasSize(2);
        assertThat(fixture.access.rolePermissionGrants).hasSize(2);
        assertThat(fixture.access.roleDataScopeGrants).hasSize(2);
    }

    @Test
    void failsInitializationWhenTemplateReferencesMissingPermission() {
        Fixture fixture = new Fixture();
        fixture.publishDefaultChannelTemplate();
        IamTenantAppInitializationExecution execution = fixture.service.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(adminContext(), TENANT_ID, APP_ID, "MANUAL")
        );

        assertThatThrownBy(() -> fixture.service.runInitialization(execution.executionId()))
                .isInstanceOf(IamTenantAppInitializationException.class)
                .hasMessageContaining("record:workbench:read");

        assertThat(fixture.repository.findExecutionById(execution.executionId()).orElseThrow().status())
                .isEqualTo(IamTenantAppInitializationExecutionStatus.FAILED);
    }

    @Test
    void creatingDifferentCodeNeverReturnsOrReplacesAnotherAppsActiveTemplate() {
        Fixture fixture = new Fixture();
        IamTenantAppInitializationTemplate existing = fixture.service.createTemplate(
                new CreateTenantAppInitializationTemplateCommand(
                        adminContext(),
                        APP_ID,
                        "platform-default",
                        "Platform Console 默认初始化",
                        "Platform Console 租户开通默认初始化配置"
                )
        );

        IamTenantAppInitializationTemplate createdAgain = fixture.service.createTemplate(
                new CreateTenantAppInitializationTemplateCommand(
                        adminContext(),
                        APP_ID,
                        "test",
                        "test",
                        "第二套初始化配置"
                )
        );

        assertThat(createdAgain.templateId()).isNotEqualTo(existing.templateId());
        assertThat(createdAgain.templateCode()).isEqualTo("test");
        assertThat(createdAgain.activeVersionId()).isNull();
        assertThat(createdAgain.status()).isEqualTo(IamTenantAppInitializationTemplateStatus.DISABLED);
        assertThat(fixture.repository.findActiveTemplateByAppId(APP_ID)).contains(existing);
        assertThat(fixture.service.createTemplate(new CreateTenantAppInitializationTemplateCommand(
                adminContext(),APP_ID,"test","Different presentation","repeat"))).isEqualTo(createdAgain);
        assertThat(fixture.repository.templates.values()).extracting(IamTenantAppInitializationTemplate::templateCode)
                .containsExactlyInAnyOrder("platform-default","test");
    }

    @Test
    void rejectsInitializationForCurrentTenantCurrentApp() {
        Fixture fixture = new Fixture();
        fixture.publishDefaultChannelTemplate();

        assertThatThrownBy(() -> fixture.service.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(adminContext(), 1L, APP_ID, "MANUAL")
        )).isInstanceOf(IamTenantAppInitializationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_TENANT_APP_INIT_CURRENT_TENANT_APP_NOT_ALLOWED");
        assertThat(fixture.repository.executions).isEmpty();
    }

    @Test
    void publishesNextVersionFromExistingTemplateVersionsNotTemplateOptimisticLockVersion() {
        Fixture fixture = new Fixture();
        IamTenantAppInitializationTemplate template = fixture.seedPublishedTemplateWithOptimisticVersionNoZero();

        IamTenantAppInitializationTemplateVersion version = fixture.service.publishTemplateVersion(
                new PublishTenantAppInitializationVersionCommand(
                        adminContext(),
                        template.templateId(),
                        "外部成员默认权限第二版",
                        List.of(new IamTenantAppInitializationRoleDefinition(
                                "EXTERNAL",
                                "外部成员",
                                "EXTERNAL",
                                "外部成员默认角色"
                        )),
                        List.of(),
                        List.of(),
                        List.of()
                )
        );

        assertThat(version.versionNo()).isEqualTo(2L);
    }

    @Test
    void switchesActiveTemplateVersionAndNewExecutionsUseTheSelectedVersion() {
        Fixture fixture = new Fixture();
        IamTenantAppInitializationTemplateVersion firstVersion = fixture.publishDefaultChannelTemplate();
        IamTenantAppInitializationTemplateVersion secondVersion = fixture.publishDefaultChannelTemplate();

        IamTenantAppInitializationTemplateVersion activated = fixture.service.activateTemplateVersion(
                adminContext(),
                firstVersion.templateId(),
                firstVersion.versionId()
        );
        IamTenantAppInitializationExecution execution = fixture.service.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(adminContext(), TENANT_ID, APP_ID, "MANUAL")
        );

        assertThat(secondVersion.versionId()).isNotEqualTo(firstVersion.versionId());
        assertThat(activated.versionId()).isEqualTo(firstVersion.versionId());
        assertThat(fixture.repository.findActiveTemplateByAppId(APP_ID).orElseThrow().activeVersionId())
                .isEqualTo(firstVersion.versionId());
        assertThat(execution.templateVersionId()).isEqualTo(firstVersion.versionId());
    }

    @Test
    void rejectsDeletingCurrentActiveTemplateVersion() {
        Fixture fixture = new Fixture();
        IamTenantAppInitializationTemplateVersion version = fixture.publishDefaultChannelTemplate();

        assertThatThrownBy(() -> fixture.service.deleteTemplateVersion(
                adminContext(),
                version.templateId(),
                version.versionId()
        ))
                .isInstanceOf(IamTenantAppInitializationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_TENANT_APP_INIT_ACTIVE_VERSION_DELETE_FORBIDDEN");
        assertThat(fixture.repository.findTemplateVersionById(version.appId(), version.versionId())).isPresent();
    }

    @Test
    void rejectsDeletingTemplateVersionReferencedByInitializationExecution() {
        Fixture fixture = new Fixture();
        IamTenantAppInitializationTemplateVersion firstVersion = fixture.publishDefaultChannelTemplate();
        IamTenantAppInitializationExecution execution = fixture.service.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(adminContext(), TENANT_ID, APP_ID, "MANUAL")
        );
        fixture.publishDefaultChannelTemplate();

        assertThat(execution.templateVersionId()).isEqualTo(firstVersion.versionId());
        assertThatThrownBy(() -> fixture.service.deleteTemplateVersion(
                adminContext(),
                firstVersion.templateId(),
                firstVersion.versionId()
        )).isInstanceOf(IamTenantAppInitializationException.class)
                .extracting("errorCode")
                .isEqualTo("IAM_TENANT_APP_INIT_VERSION_IN_USE");
        assertThat(fixture.repository.findTemplateVersionById(firstVersion.appId(), firstVersion.versionId())).isPresent();
    }

    @Test
    void rejectsDeletingPublishedHistoryEvenWhenItIsNotCurrentAndNotReferenced() {
        Fixture fixture = new Fixture();
        IamTenantAppInitializationTemplateVersion firstVersion = fixture.publishDefaultChannelTemplate();
        IamTenantAppInitializationTemplateVersion secondVersion = fixture.publishDefaultChannelTemplate();

        assertThatThrownBy(() -> fixture.service.deleteTemplateVersion(adminContext(), firstVersion.templateId(), firstVersion.versionId()))
                .isInstanceOf(IamTenantAppInitializationException.class)
                .extracting("errorCode").isEqualTo("IAM_TENANT_APP_INIT_PUBLISHED_VERSION_DELETE_FORBIDDEN");

        assertThat(fixture.repository.findActiveTemplateByAppId(APP_ID).orElseThrow().activeVersionId())
                .isEqualTo(secondVersion.versionId());
        assertThat(fixture.repository.findTemplateVersionById(firstVersion.appId(), firstVersion.versionId())).isPresent();
        assertThat(fixture.repository.findTemplateVersionsByTemplateId(firstVersion.appId(), firstVersion.templateId()))
                .extracting(IamTenantAppInitializationTemplateVersion::versionId)
                .containsExactlyInAnyOrder(secondVersion.versionId(), firstVersion.versionId());
    }

    @Test
    void repositoryFixtureRejectsDuplicateTemplateVersionNumber() {
        Fixture fixture = new Fixture();
        IamTenantAppInitializationTemplate template = fixture.seedPublishedTemplateWithOptimisticVersionNoZero();

        assertThatThrownBy(() -> fixture.repository.saveTemplateVersion(new IamTenantAppInitializationTemplateVersion(
                20003L,
                template.templateId(),
                APP_ID,
                1L,
                IamTenantAppInitializationVersionStatus.PUBLISHED,
                "duplicate",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                PrincipalType.SYS_USER,
                OPERATOR_ID,
                NOW,
                NOW
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessage("duplicate tenant app initialization template version number");
    }

    private static IamPermission globalPermission(Long permissionId, String permissionCode) {
        String[] parts = permissionCode.split(":");
        return new IamPermission(
                null,
                null,
                MetadataScope.GLOBAL,
                permissionId,
                permissionCode,
                permissionCode,
                IamPermissionType.API,
                parts[0] + ":" + parts[1],
                parts[2],
                IamPermissionStatus.ACTIVE,
                false,
                IamApiKeyPermissionRiskLevel.FORBIDDEN,
                null,
                NOW,
                NOW
        , MetadataMaintenanceActor.system("fixture:IamTenantAppInitializationServiceTest"), MetadataMaintenanceActor.system("fixture:IamTenantAppInitializationServiceTest"), 0L);
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, OPERATOR_ID, "admin", "INTERNAL"),
                Set.of("SUPER_ADMIN"),
                Set.of("*"),
                List.of(new SecurityDataScope("iam:tenant", DataScopeType.ALL, null)),
                "trace-1"
        );
    }

    private static final class Fixture {
        private final SequentialIdSupplier ids = new SequentialIdSupplier(
                10001L,
                10002L,
                10003L,
                10004L,
                10005L,
                10006L,
                10007L,
                10008L,
                10009L,
                10010L
        );
        private final RecordingInitializationRepository repository = new RecordingInitializationRepository();
        private final RecordingAccessRepository access = new RecordingAccessRepository();
        private final IamTenantAppInitializationService service = new IamTenantAppInitializationService(
                repository,
                access,
                ids,
                CLOCK,
                org.springframework.transaction.support.TransactionOperations.withoutTransaction(),
                io.saasforge.iam.port.IamAccessInvalidationPort.uncached()
        );

        private IamTenantAppInitializationTemplate seedPublishedTemplateWithOptimisticVersionNoZero() {
            IamTenantAppInitializationTemplate template = new IamTenantAppInitializationTemplate(
                    20001L,
                    APP_ID,
                    "platform-default",
                    "Platform Console 默认初始化",
                    IamTenantAppInitializationTemplateStatus.ACTIVE,
                    20002L,
                    "Platform Console 租户开通默认初始化配置",
                    PrincipalType.SYSTEM,
                    null,
                    PrincipalType.SYSTEM,
                    null,
                    NOW,
                    NOW,
                    0L
            );
            IamTenantAppInitializationTemplateVersion version = new IamTenantAppInitializationTemplateVersion(
                    20002L,
                    template.templateId(),
                    APP_ID,
                    1L,
                    IamTenantAppInitializationVersionStatus.PUBLISHED,
                    "外部成员默认权限、角色和数据范围",
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    PrincipalType.SYSTEM,
                    null,
                    NOW,
                    NOW
            );
            repository.saveTemplate(template);
            repository.saveTemplateVersion(version);
            repository.activeVersionId = version.versionId();
            return template;
        }

        private IamTenantAppInitializationTemplateVersion publishDefaultChannelTemplate() {
            return publishChannelTemplate(IamUserType.EXTERNAL);
        }

        private IamTenantAppInitializationTemplateVersion publishChannelTemplate(IamUserType userType) {
            IamTenantAppInitializationTemplate template = service.createTemplate(new CreateTenantAppInitializationTemplateCommand(
                    adminContext(),
                    APP_ID,
                    "platform-default",
                    "Platform Console 默认初始化",
                    "Platform Console 租户开通默认初始化"
            ));
            return service.publishTemplateVersion(new PublishTenantAppInitializationVersionCommand(
                    adminContext(),
                    template.templateId(),
                    "外部成员默认权限",
                    List.of(new IamTenantAppInitializationRoleDefinition(
                            "EXTERNAL",
                            "外部成员",
                            userType.name(),
                            "外部成员默认角色"
                    )),
                    List.of(
                            new IamTenantAppInitializationDataScopeDefinition(
                                    "record:workbench",
                                    DataScopeType.ASSIGNED,
                                    null,
                                    null,
                                    "外部成员工作台自有数据"
                            ),
                            new IamTenantAppInitializationDataScopeDefinition(
                                    "order:order",
                                    DataScopeType.ASSIGNED,
                                    null,
                                    null,
                                    "渠道订单自有数据"
                            )
                    ),
                    List.of(
                            new IamTenantAppInitializationRolePermissionGrantDefinition(
                                    "EXTERNAL",
                                    "record:workbench:read"
                            ),
                            new IamTenantAppInitializationRolePermissionGrantDefinition(
                                    "EXTERNAL",
                                    "order:order:read"
                            )
                    ),
                    List.of(
                            new IamTenantAppInitializationRoleDataScopeGrantDefinition(
                                    "EXTERNAL",
                                    "record:workbench",
                                    DataScopeType.ASSIGNED,
                                    null,
                                    null
                            ),
                            new IamTenantAppInitializationRoleDataScopeGrantDefinition(
                                    "EXTERNAL",
                                    "order:order",
                                    DataScopeType.ASSIGNED,
                                    null,
                                    null
                            )
                    )
            ));
        }
    }

    private static final class RecordingInitializationRepository implements IamTenantAppInitializationRepository {
        @Override public List<IamTenantAppInitializationTemplateVersion> listExactVersions(Long appId,Long templateId) {
            return versions.values().stream().filter(value->value.appId().equals(appId)&&value.templateId().equals(templateId))
                    .sorted(java.util.Comparator.comparingLong(IamTenantAppInitializationTemplateVersion::versionNo).reversed()).toList();
        }
        private final Map<Long, Publication> publications=new LinkedHashMap<>();
        @Override public void lockApp(Long appId) { }
        @Override public void recordPublication(Publication publication) { publications.put(publication.versionId(),publication); }
        @Override public Optional<Publication> findPublication(Long appId,Long templateId,Long versionId) {
            return Optional.ofNullable(publications.get(versionId)).filter(value->value.appId().equals(appId)&&value.templateId().equals(templateId));
        }

        @Override public Optional<IamTenantAppInitializationTemplate> findExactTemplate(Long appId, Long templateId) { return findTemplateById(templateId).filter(t -> t.appId().equals(appId)); }
        @Override public Optional<IamTenantAppInitializationTemplate> lockExactTemplate(Long appId, Long templateId) { return findExactTemplate(appId, templateId); }
        @Override public List<IamTenantAppInitializationTemplateVersion> pageExactVersions(Long appId, Long templateId, int offset, int limit) { return versions.values().stream().filter(v -> v.appId().equals(appId) && v.templateId().equals(templateId)).sorted(java.util.Comparator.comparingLong(IamTenantAppInitializationTemplateVersion::versionNo).reversed()).skip(offset).limit(limit).toList(); }
        @Override public long countExactVersions(Long appId, Long templateId) { return versions.values().stream().filter(v -> v.appId().equals(appId) && v.templateId().equals(templateId)).count(); }
        @Override public Optional<IamTenantAppInitializationTemplateVersion> findExactVersion(Long appId, Long templateId, Long versionId) { return findTemplateVersionById(appId, versionId).filter(v -> v.appId().equals(appId) && v.templateId().equals(templateId)); }

        private final Map<Long, IamTenantAppInitializationTemplate> templates = new LinkedHashMap<>();
        private final Map<Long, IamTenantAppInitializationTemplateVersion> versions = new LinkedHashMap<>();
        private final Map<Long, IamTenantAppInitializationExecution> executions = new LinkedHashMap<>();
        private Long activeVersionId;

        @Override
        public void saveTemplate(IamTenantAppInitializationTemplate template) {
            templates.put(template.templateId(), template);
        }

        @Override
        public Optional<IamTenantAppInitializationTemplate> findTemplateById(Long templateId) {
            return Optional.ofNullable(templates.get(templateId));
        }

        @Override
        public Optional<IamTenantAppInitializationTemplate> findTemplateByAppIdAndCode(Long appId, String templateCode) {
            return templates.values().stream()
                    .filter(template -> Objects.equals(template.appId(), appId))
                    .filter(template -> template.templateCode().equals(templateCode))
                    .findFirst();
        }

        @Override
        public List<IamTenantAppInitializationTemplate> findTemplatesByAppId(Long appId) {
            return templates.values().stream()
                    .filter(template -> Objects.equals(template.appId(), appId))
                    .toList();
        }

        @Override
        public Optional<IamTenantAppInitializationTemplate> findActiveTemplateByAppId(Long appId) {
            return templates.values().stream()
                    .filter(template -> Objects.equals(template.appId(), appId))
                    .filter(template -> template.status() == IamTenantAppInitializationTemplateStatus.ACTIVE)
                    .findFirst();
        }

        @Override
        public void saveTemplateVersion(IamTenantAppInitializationTemplateVersion version) {
            boolean duplicateVersionNo = versions.values().stream()
                    .filter(existing -> Objects.equals(existing.templateId(), version.templateId()))
                    .filter(existing -> !Objects.equals(existing.versionId(), version.versionId()))
                    .anyMatch(existing -> existing.versionNo() == version.versionNo());
            if (duplicateVersionNo) {
                throw new IllegalStateException("duplicate tenant app initialization template version number");
            }
            versions.put(version.versionId(), version);
        }

        @Override
        public Optional<IamTenantAppInitializationTemplateVersion> findTemplateVersionById(Long appId, Long versionId) {
            return Optional.ofNullable(versions.get(versionId)).filter(version -> version.appId().equals(appId));
        }

        @Override
        public List<IamTenantAppInitializationTemplateVersion> findTemplateVersionsByTemplateId(Long appId, Long templateId) {
            return versions.values().stream()
                    .filter(version -> Objects.equals(version.appId(), appId) && Objects.equals(version.templateId(), templateId))
                    .toList();
        }

        @Override
        public Optional<IamTenantAppInitializationTemplateVersion> findActiveVersionByAppId(Long appId) {
            return Optional.ofNullable(activeVersionId).map(versions::get);
        }

        @Override
        public void activateTemplateVersion(
                Long templateId,
                Long versionId,
                PrincipalType updatedByType,
                Long updatedById,
                Instant now
        ) {
            activeVersionId = versionId;
            IamTenantAppInitializationTemplate template = templates.get(templateId);
            templates.put(templateId, template.withActiveVersion(versionId, updatedByType, updatedById, now));
        }

        @Override
        public boolean existsExecutionByTemplateVersionId(Long versionId) {
            return executions.values().stream()
                    .anyMatch(execution -> Objects.equals(execution.templateVersionId(), versionId));
        }

        @Override
        public void deleteTemplateVersion(Long templateId, Long versionId) {
            versions.remove(versionId);
        }

        @Override
        public void saveExecution(IamTenantAppInitializationExecution execution) {
            executions.put(execution.executionId(), execution);
        }

        @Override
        public Optional<IamTenantAppInitializationExecution> findExecutionById(Long executionId) {
            return Optional.ofNullable(executions.get(executionId));
        }

        @Override
        public Optional<IamTenantAppInitializationExecution> findExecutionByIdempotencyKey(
                Long tenantId,
                String idempotencyKey
        ) {
            return executions.values().stream()
                    .filter(execution -> Objects.equals(execution.tenantId(), tenantId))
                    .filter(execution -> execution.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }
    }

    private static final class RecordingAccessRepository implements IamAccessRepository {
        @Override
        public io.saasforge.iam.core.access.IamAccessProfile findAccessProfile(
                Long tenantId, io.saasforge.iam.core.user.IamUser user, Long appId) {
            return findAccessProfile(tenantId, user.userId(), appId);
        }

        private final Map<String, IamRole> roles = new LinkedHashMap<>();
        private final Map<String, IamDataScope> dataScopes = new LinkedHashMap<>();
        private final Map<String, IamPermission> permissions = new LinkedHashMap<>();
        private final List<IamRolePermissionGrant> rolePermissionGrants = new ArrayList<>();
        private final List<IamRoleDataScopeGrant> roleDataScopeGrants = new ArrayList<>();

        @Override
        public IamAccessProfile findAccessProfile(Long tenantId, Long userId, Long appId) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void saveRole(IamRole role) {
            roles.put(role.tenantId() + ":" + role.roleCode(), role);
        }

        @Override
        public boolean updatePermission(IamPermission permission, long expectedVersionNo) {
            throw new UnsupportedOperationException("permission maintenance is not used in this fixture");
        }

        @Override
        public void insertPermission(IamPermission permission) {
            permissions.put(permission.permissionCode(), permission);
        }

        @Override
        public Optional<IamRole> findRoleById(Long tenantId, Long roleId) {
            return roles.values().stream()
                    .filter(role -> Objects.equals(role.tenantId(), tenantId))
                    .filter(role -> Objects.equals(role.roleId(), roleId))
                    .findFirst();
        }

        @Override
        public Optional<IamRole> findRoleByCode(Long tenantId, String roleCode) {
            return Optional.ofNullable(roles.get(tenantId + ":" + roleCode));
        }

        @Override
        public Optional<IamPermission> findPermissionById(Long tenantId, Long appId, Long permissionId) {
            return permissions.values().stream()
                    .filter(permission -> Objects.equals(permission.permissionId(), permissionId))
                    .findFirst();
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamPermission> findPermissionForMetadataOwner(
                io.saasforge.metadata.MetadataScope scope, Long appId, Long tenantId, String code) {
            return findPermissions(tenantId, appId, null).stream()
                    .filter(permission -> permission.permissionCode().equals(code))
                    .filter(permission -> permission.metadataScope() == io.saasforge.metadata.MetadataScope.GLOBAL
                            || scope != io.saasforge.metadata.MetadataScope.GLOBAL
                            && permission.metadataScope() == io.saasforge.metadata.MetadataScope.APP
                            && java.util.Objects.equals(permission.appId(), appId)
                            || scope == io.saasforge.metadata.MetadataScope.TENANT
                            && java.util.Objects.equals(permission.appId(), appId) && java.util.Objects.equals(permission.tenantId(), tenantId))
                    .sorted(java.util.Comparator.comparingInt(permission -> -permission.metadataScope().ordinal())).findFirst();
        }

        @Override
        public Optional<IamPermission> findPermissionByCode(Long tenantId, Long appId, String permissionCode) {
            return Optional.ofNullable(permissions.get(permissionCode));
        }

        @Override
        public List<IamRole> findRoles(Long tenantId) {
            return roles.values().stream()
                    .filter(role -> Objects.equals(role.tenantId(), tenantId))
                    .toList();
        }

        private List<IamPermission> permissionsForTenant(Long tenantId) {
            return List.copyOf(permissions.values());
        }

        @Override
        public List<Long> findRolePermissionIds(Long tenantId, Long roleId) {
            return rolePermissionGrants.stream()
                    .filter(grant -> Objects.equals(grant.tenantId(), tenantId))
                    .filter(grant -> Objects.equals(grant.roleId(), roleId))
                    .map(IamRolePermissionGrant::permissionId)
                    .toList();
        }

        @Override
        public void removeRolePermissions(Long tenantId, Long roleId, List<Long> permissionIds) {
            throw new UnsupportedOperationException("unused by this fixture");
        }

        @Override
        public void replaceRolePermissions(Long tenantId, Long roleId, List<IamRolePermissionGrant> grants) {
            throw new UnsupportedOperationException("initialization must not replace role permissions");
        }

        @Override
        public void replaceUserRoles(Long tenantId, Long userId, List<IamUserRoleGrant> grants) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void saveDataScope(IamDataScope dataScope) {
            dataScopes.put(dataScopeKey(dataScope.tenantId(), dataScope.resourceCode(), dataScope.scopeType(),
                    dataScope.bindingType(), dataScope.bindingId()), dataScope);
        }

        @Override
        public Optional<IamDataScope> findDataScope(
                Long tenantId,
                String resourceCode,
                DataScopeType scopeType,
                String bindingType,
                String bindingId
        ) {
            return Optional.ofNullable(dataScopes.get(dataScopeKey(tenantId, resourceCode, scopeType, bindingType, bindingId)));
        }

        @Override
        public List<Long> findRoleDataScopeIds(Long tenantId, Long roleId) {
            return roleDataScopeGrants.stream()
                    .filter(grant -> Objects.equals(grant.tenantId(), tenantId))
                    .filter(grant -> Objects.equals(grant.roleId(), roleId))
                    .map(IamRoleDataScopeGrant::dataScopeId)
                    .toList();
        }

        @Override
        public List<IamRolePermissionGrant> addRolePermissions(List<IamRolePermissionGrant> grants) {
            List<IamRolePermissionGrant> inserted = new ArrayList<>();
            for (IamRolePermissionGrant grant : grants) {
                boolean exists = rolePermissionGrants.stream().anyMatch(existing ->
                        Objects.equals(existing.tenantId(), grant.tenantId())
                                && Objects.equals(existing.roleId(), grant.roleId())
                                && Objects.equals(existing.permissionId(), grant.permissionId()));
                if (!exists) {
                    rolePermissionGrants.add(grant);
                    inserted.add(grant);
                }
            }
            return inserted;
        }

        private static String dataScopeKey(
                Long tenantId,
                String resourceCode,
                DataScopeType scopeType,
                String bindingType,
                String bindingId
        ) {
            return tenantId + ":" + resourceCode + ":" + scopeType + ":" + bindingType + ":" + bindingId;
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.access.IamRole> lockRoleById(Long tenantId, Long roleId) {
                return findRoleById(tenantId, roleId);
            }

        @Override
        public java.util.Optional<io.saasforge.iam.core.user.IamUser> findUserById(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("findUserById is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamRole> findRolesByUserId(Long tenantId, Long userId) {
                throw new UnsupportedOperationException("findRolesByUserId is not implemented");
            }

        @Override
        public io.saasforge.iam.application.IamRoleUserPage findRoleUsers(io.saasforge.iam.application.IamRoleUserQuery query) {
                throw new UnsupportedOperationException("findRoleUsers is not implemented");
            }

        @Override
        public boolean userHasRole(Long tenantId, Long userId, Long roleId) {
                throw new UnsupportedOperationException("userHasRole is not implemented");
            }

        @Override
        public long countActiveUsersByRoleCode(Long tenantId, String roleCode) {
                throw new UnsupportedOperationException("countActiveUsersByRoleCode is not implemented");
            }

        @Override
        public long countUserRoles(Long tenantId, Long roleId) {
                throw new UnsupportedOperationException("countUserRoles is not implemented");
            }

        @Override
        public void deleteRole(Long tenantId, Long roleId, IamScopeChangeSource source) {
                throw new UnsupportedOperationException("deleteRole is not implemented");
            }

        @Override
        public void deleteUserRolesByTenantId(Long tenantId) {
                throw new UnsupportedOperationException("deleteUserRolesByTenantId is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamPermission> findPermissions(Long tenantId, Long appId, io.saasforge.iam.core.access.IamPermissionType permissionType) {
                throw new UnsupportedOperationException("permission queries require an app-scoped implementation");
            }

        @Override
        public java.util.Set<String> findApiKeyEnabledPermissionCodes(Long tenantId, Long appId) {
                return java.util.Set.of();
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamUserRoleGrant> addUserRoles(java.util.List<io.saasforge.iam.core.access.IamUserRoleGrant> grants) {
                throw new UnsupportedOperationException("addUserRoles is not implemented");
            }

        @Override
        public void removeUserRole(Long tenantId, Long userId, Long roleId) {
                throw new UnsupportedOperationException("removeUserRole is not implemented");
            }

        @Override
        public java.util.List<io.saasforge.iam.core.access.IamDataScope> findDataScopes(Long tenantId) {
                return dataScopes.values().stream().filter(scope -> scope.tenantId().equals(tenantId)).toList();
            }

        @Override
        public void changeRoleDataScopes(Long tenantId, Long roleId, java.util.List<Long> removedScopeIds,
                java.util.List<io.saasforge.iam.core.access.IamRoleDataScopeGrant> grants, IamScopeChangeSource source) {
            assertThat(removedScopeIds).isEmpty();
            assertThat(source.actorType()).isEqualTo(PrincipalType.SYSTEM);
            assertThat(source.actorId()).isNull();
            assertThat(source.initializationExecutionId()).isNotNull();
            roleDataScopeGrants.addAll(grants);
        }
    }
}
