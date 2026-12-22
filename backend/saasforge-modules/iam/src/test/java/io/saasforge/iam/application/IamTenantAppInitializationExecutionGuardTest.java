package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecution;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecutionStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IamTenantAppInitializationExecutionGuardTest {

    private static final Instant NOW = Instant.parse("2026-10-01T01:00:00Z");

    @Test
    void oldExecutionRetriesRejectDisabledAndDraftVersionsBeforeAnyAccessWrites() {
        for (IamTenantAppInitializationVersionStatus versionStatus : List.of(
                IamTenantAppInitializationVersionStatus.DISABLED, IamTenantAppInitializationVersionStatus.DRAFT)) {
            for (IamTenantAppInitializationExecutionStatus executionStatus : List.of(
                    IamTenantAppInitializationExecutionStatus.PENDING,
                    IamTenantAppInitializationExecutionStatus.RUNNING,
                    IamTenantAppInitializationExecutionStatus.FAILED)) {
                Fixture fixture = new Fixture(10L, versionStatus, executionStatus);

                assertThatThrownBy(() -> fixture.service.runInitialization(fixture.execution.get().executionId()))
                        .as("version %s, retried execution %s", versionStatus, executionStatus)
                        .isInstanceOf(IamTenantAppInitializationException.class)
                        .hasMessage("tenant app initialization template version is not published: 1010");

                verifyNoInteractions(fixture.access);
                assertThat(fixture.execution.get().status()).isEqualTo(IamTenantAppInitializationExecutionStatus.FAILED);
                assertThat(fixture.execution.get().errorSummary()).contains("version is not published");
            }
        }
    }

    @Test
    void publishedVersionsForTwoAppsStillInitializeTheirOwnRolesAndPermissionScopes() {
        for (long appId : List.of(10L, 20L)) {
            Fixture fixture = new Fixture(appId, IamTenantAppInitializationVersionStatus.PUBLISHED,
                    IamTenantAppInitializationExecutionStatus.PENDING);

            var result = fixture.service.runInitialization(fixture.execution.get().executionId());

            assertThat(result.status()).isEqualTo(IamTenantAppInitializationExecutionStatus.SUCCEEDED);
            assertThat(result.summary()).containsEntry("roleCount", 1)
                    .containsEntry("dataScopeCount", 1).containsEntry("rolePermissionGrantCount", 1)
                    .containsEntry("roleDataScopeGrantCount", 1);
            ArgumentCaptor<IamRole> roles = ArgumentCaptor.forClass(IamRole.class);
            verify(fixture.access).saveRole(roles.capture());
            assertThat(roles.getValue().roleCode()).isEqualTo("APP_" + appId + "_VIEWER");
            verify(fixture.access).findPermissionByCode(9001L, appId, "record:app-" + appId + ":read");
            verify(fixture.access).addRolePermissions(any());
            var source = ArgumentCaptor.forClass(io.saasforge.iam.core.access.IamScopeChangeSource.class);
            verify(fixture.access).changeRoleDataScopes(eq(9001L), eq(roles.getValue().roleId()), eq(List.of()), any(), source.capture());
            assertThat(source.getValue().sourceAppId()).isEqualTo(appId);
            assertThat(source.getValue().initializationExecutionId()).isEqualTo(fixture.execution.get().executionId());
            assertThat(source.getValue().actorType()).isEqualTo(PrincipalType.SYSTEM);
            assertThat(source.getValue().actorId()).isNull();
            assertThat(fixture.execution.get().appId()).isEqualTo(appId);
            assertThat(fixture.execution.get().status()).isEqualTo(IamTenantAppInitializationExecutionStatus.SUCCEEDED);
        }
    }

    private static final class Fixture {
        private final IamTenantAppInitializationRepository repository = mock(IamTenantAppInitializationRepository.class);
        private final IamAccessRepository access = mock(IamAccessRepository.class);
        private final AtomicReference<IamTenantAppInitializationExecution> execution;
        private final IamTenantAppInitializationService service;

        private Fixture(Long appId, IamTenantAppInitializationVersionStatus versionStatus,
                        IamTenantAppInitializationExecutionStatus executionStatus) {
            Long versionId = 1000L + appId;
            Long templateId = 2000L + appId;
            String roleCode = "APP_" + appId + "_VIEWER";
            String resourceCode = "record:app-" + appId;
            String permissionCode = resourceCode + ":read";
            var version = new IamTenantAppInitializationTemplateVersion(
                    versionId, templateId, appId, 1L, versionStatus, "Generic initialization",
                    List.of(new IamTenantAppInitializationRoleDefinition(roleCode, "Viewer", "EXTERNAL", null)),
                    List.of(new IamTenantAppInitializationDataScopeDefinition(resourceCode, DataScopeType.SELF, null, null, null)),
                    List.of(new IamTenantAppInitializationRolePermissionGrantDefinition(roleCode, permissionCode)),
                    List.of(new IamTenantAppInitializationRoleDataScopeGrantDefinition(roleCode, resourceCode, DataScopeType.SELF, null, null)),
                    PrincipalType.SYS_USER, 1001L, NOW, NOW
            );
            execution = new AtomicReference<>(new IamTenantAppInitializationExecution(
                    3000L + appId, 9001L, appId, templateId, versionId, executionStatus,
                    "MANUAL", 4000L + appId, "execution-" + appId, Map.of(), null,
                    PrincipalType.SYSTEM, null, NOW, null, NOW, NOW, 5L
            ));
            when(repository.findExecutionById(execution.get().executionId()))
                    .thenAnswer(ignored -> Optional.of(execution.get()));
            when(repository.findTemplateVersionById(appId, versionId)).thenReturn(Optional.of(version));
            doAnswer(invocation -> {
                execution.set(invocation.getArgument(0));
                return null;
            }).when(repository).saveExecution(any());
            when(access.findRoleByCode(9001L, roleCode)).thenReturn(Optional.empty());
            when(access.findDataScope(eq(9001L), eq(resourceCode), eq(DataScopeType.SELF), any(), any()))
                    .thenReturn(Optional.empty());
            IamPermission permission = mock(IamPermission.class);
            when(permission.permissionId()).thenReturn(501L);
            when(access.findPermissionByCode(9001L, appId, permissionCode)).thenReturn(Optional.of(permission));
            when(access.findRolePermissionIds(any(), any())).thenReturn(List.of());
            when(access.findRoleDataScopeIds(any(), any())).thenReturn(List.of());
            when(access.addRolePermissions(any())).thenAnswer(invocation -> invocation.getArgument(0));
            AtomicLong ids = new AtomicLong(8000L);
            service = new IamTenantAppInitializationService(repository, access, ids::incrementAndGet,
                    Clock.fixed(NOW, ZoneOffset.UTC),
                    org.springframework.transaction.support.TransactionOperations.withoutTransaction(),
                    io.saasforge.iam.port.IamAccessInvalidationPort.uncached());
        }
    }
}
