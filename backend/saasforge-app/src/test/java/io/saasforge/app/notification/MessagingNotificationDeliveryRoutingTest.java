package io.saasforge.app.notification;

import io.saasforge.app.notification.messaging.MessagingNotificationDeliveryRouting;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultSelection;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessagingNotificationDeliveryRoutingTest {
    private final MessagingBindingUseCatalog catalog = mock(MessagingBindingUseCatalog.class);
    private final MessagingNotificationDeliveryRouting routing = new MessagingNotificationDeliveryRouting(catalog);
    private static final MessagingBindingUseCatalog.Target TARGET = new MessagingBindingUseCatalog.Target("primary", "Primary", "KAFKA", "jobs");

    @Test void onlyAnUnconfiguredAppDefaultUsesThreadAndAnotherAppsSelectionCannotFillIt() {
        when(catalog.lockDefaultSelection(11L, "async-job")).thenReturn(new DefaultSelection(DefaultState.UNCONFIGURED, null, null));
        when(catalog.lockDefaultSelection(22L, "async-job")).thenReturn(new DefaultSelection(DefaultState.AVAILABLE, "primary", TARGET));

        assertThat(routing.resolve(context(11L), null)).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(routing.resolve(context(22L), null)).isEqualTo(AsyncJobTriggerMode.MQ);
    }

    @Test void anUnavailableDefaultFailsInsteadOfChangingExecutionMode() {
        when(catalog.lockDefaultSelection(11L, "async-job")).thenReturn(new DefaultSelection(DefaultState.UNAVAILABLE, "primary", null));

        assertThatThrownBy(() -> routing.resolve(context(11L), null)).isInstanceOfSatisfying(NotificationException.class,
                error -> assertThat(error.errorCode()).isEqualTo("NOTIFICATION_MQ_DEFAULT_UNAVAILABLE"));
    }

    @Test void explicitTargetsUseMqWithoutReadingAnUnrelatedDefault() {
        when(catalog.lockDefaultSelection(11L, "async-job")).thenThrow(new AssertionError("named selection must not resolve defaults"));

        assertThat(routing.resolve(context(11L), "other-target")).isEqualTo(AsyncJobTriggerMode.MQ);
    }

    @Test void lookupAndMissingConfigurationMechanismsCannotMasqueradeAsAbsence() {
        var failure = new IllegalStateException("database unavailable");
        when(catalog.lockDefaultSelection(11L, "async-job")).thenThrow(failure);
        assertThatThrownBy(() -> routing.resolve(context(11L), null)).isSameAs(failure);
        assertThatThrownBy(() -> routing.resolve(null, null)).isInstanceOf(NullPointerException.class);
    }

    static SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(1L,"fixture","ORGANIZATION","Fixture",1),
                new AppContext(app,"app-"+app,"App "+app,1),
                new SecurityActor(PrincipalType.SYS_USER,7L,"Operator","INTERNAL"),Set.of(),
                Set.of("notification:message:manage","messaging:binding:use"),List.of(),"route");
    }
}
