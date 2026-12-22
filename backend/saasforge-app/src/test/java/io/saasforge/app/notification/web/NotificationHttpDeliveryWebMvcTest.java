package io.saasforge.app.notification.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.notification.application.http.NotificationHttpReconciliationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import java.util.List;
import java.util.Set;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NotificationHttpDeliveryController.class)
class NotificationHttpDeliveryWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean NotificationHttpReconciliationService owner;

    @Test void reconciliationRequiresIndependentPermissionAndRejectsClientActorFields() throws Exception {
        var reader=new SecurityContext(new TenantContext(7L,"tenant","BUSINESS","Tenant",1L),new AppContext(11L,"app","App",1L),
                new SecurityActor(PrincipalType.SYS_USER,1001L,"user","INTERNAL"),Set.of(),Set.of("notification:message:read","notification:message:manage"),List.of(new io.saasforge.security.SecurityDataScope("notification:message",io.saasforge.security.DataScopeType.ALL,null)),"trace");
        org.mockito.Mockito.when(authorizationPort.authorize(any(),any())).thenAnswer(call -> {
            SecurityContext current=call.getArgument(0);
            io.saasforge.security.AuthorizationRequest required=call.getArgument(1);
            return current.permissionCodes().contains(required.permissionCode())
                    ?io.saasforge.security.PermissionDecision.allowed():io.saasforge.security.PermissionDecision.denied("AUTH_FORBIDDEN","missing permission");
        });
        String body="{\"expectedVersion\":\"1\",\"actionKey\":\"action-123\",\"decision\":\"CONFIRM_ACCEPTED\",\"evidenceReference\":\"ticket:notification:30\"}";
        mockMvc.perform(post("/api/v1/notifications/deliveries/30/http/reconcile").header("Authorization",bearer(reader))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        var operator=new SecurityContext(reader.tenantContext(),reader.appContext(),reader.actor(),Set.of(),Set.of("notification:message:reconcile"),reader.dataScopes(),"trace");
        mockMvc.perform(post("/api/v1/notifications/deliveries/30/http/reconcile").header("Authorization",bearer(operator))
                .contentType(MediaType.APPLICATION_JSON).content(body.substring(0,body.length()-1)+",\"actorId\":\"666\"}"))
                .andExpect(status().isBadRequest());
        verify(owner,never()).reconcile(any());
        verify(authorizationPort,org.mockito.Mockito.atLeastOnce()).authorize(any(),org.mockito.ArgumentMatchers.argThat(
                request -> request.permissionCode().equals("notification:message:reconcile") && request.resourceCode().equals("notification:message")));
    }
}
