package io.saasforge.iam.core.access;

import io.saasforge.iam.application.CreatePermissionCommand;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IamPermissionDefinitionTest {
    @Test
    void rejectsIncompletePermissionCodesAtTheCommandBoundary() {
        assertThatThrownBy(() -> new CreatePermissionCommand(null, null, MetadataScope.GLOBAL,
                "metadata-route:read", "Read", IamPermissionType.API, "metadata-route", "read",
                false, IamApiKeyPermissionRiskLevel.FORBIDDEN, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsResourceAndActionThatDoNotDescribeThePermissionCode() {
        assertThatThrownBy(() -> permission("im:conversation:read", IamPermissionType.API, "im", "read", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resourceWideGrantsAreMenuPermissions() {
        assertThatThrownBy(() -> permission("notification:message:*", IamPermissionType.BUTTON,
                "notification:message", "*", false)).isInstanceOf(IllegalArgumentException.class);
        permission("notification:message:*", IamPermissionType.MENU, "notification:message", "*", false);
    }

    @Test
    void apiKeyOptInOnlyAppliesToServerActions() {
        assertThatThrownBy(() -> permission("iam:role:*", IamPermissionType.MENU, "iam:role", "*", true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static IamPermission permission(String code, IamPermissionType type, String resource,
                                            String action, boolean apiKeyEnabled) {
        var time = Instant.parse("2026-10-13T00:00:00Z");
        var actor = MetadataMaintenanceActor.system("fixture:permission-definition");
        return new IamPermission(null, null, MetadataScope.GLOBAL, 901L, code, "Permission", type,
                resource, action, IamPermissionStatus.ACTIVE, apiKeyEnabled,
                apiKeyEnabled ? IamApiKeyPermissionRiskLevel.LOW : IamApiKeyPermissionRiskLevel.FORBIDDEN,
                null, time, time, actor, actor, 0);
    }
}
