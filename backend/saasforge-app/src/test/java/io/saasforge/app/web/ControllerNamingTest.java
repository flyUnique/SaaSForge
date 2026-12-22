package io.saasforge.app.web;

import io.saasforge.app.iam.web.ApiKeyController;
import io.saasforge.app.iam.web.IamAccessController;
import io.saasforge.app.iam.web.IamOrganizationController;
import io.saasforge.app.notification.web.NotificationDeliveryController;
import io.saasforge.app.notification.web.NotificationEventRuleController;
import io.saasforge.app.notification.web.NotificationInboxController;
import io.saasforge.app.notification.web.NotificationRequestController;
import io.saasforge.app.notification.web.NotificationRecipientStrategyController;
import io.saasforge.app.notification.web.NotificationTemplateController;
import io.saasforge.app.notification.web.NotificationTriggerDefinitionController;
import io.saasforge.app.todo.web.TodoController;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ControllerNamingTest {

    @Test
    void usesResourceNamesForUnifiedApiControllers() {
        assertThat(IamOrganizationController.class.getSimpleName()).isEqualTo("IamOrganizationController");
        assertThat(IamAccessController.class.getSimpleName()).isEqualTo("IamAccessController");
        assertThat(ApiKeyController.class.getSimpleName()).isEqualTo("ApiKeyController");
        assertThat(TodoController.class.getSimpleName()).isEqualTo("TodoController");
        assertThat(io.saasforge.app.workflow.web.WorkflowRunController.class.getSimpleName()).isEqualTo("WorkflowRunController");
    }

    @Test
    void splitsNotificationControllersByResourceAndPrincipal() {
        assertPrincipal(NotificationTemplateController.class, PrincipalType.SYS_USER);
        assertPrincipal(NotificationEventRuleController.class, PrincipalType.SYS_USER);
        assertPrincipal(NotificationTriggerDefinitionController.class, PrincipalType.SYS_USER);
        assertPrincipal(NotificationRequestController.class, PrincipalType.SYS_USER);
        assertPrincipal(NotificationRecipientStrategyController.class, PrincipalType.SYS_USER);
        assertPrincipal(NotificationDeliveryController.class, PrincipalType.SYS_USER);
        assertPrincipal(NotificationInboxController.class, PrincipalType.CUSTOMER);
    }

    private void assertPrincipal(Class<?> controllerType, PrincipalType principalType) {
        assertThat(controllerType.getAnnotation(RequirePrincipal.class).value()).containsExactly(principalType);
    }
}
