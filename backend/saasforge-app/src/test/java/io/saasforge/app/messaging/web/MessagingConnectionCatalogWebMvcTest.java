package io.saasforge.app.messaging.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.util.List;
import java.util.Set;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(MessagingCatalogController.class)
class MessagingConnectionCatalogWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean BrokerClientFactory broker;
    @BeforeEach void configureBroker() { when(broker.brokerType()).thenReturn(MessageBrokerType.KAFKA); }
    private SecurityContext connectionReader() {
        var identity=adminContext();
        return new SecurityContext(identity.tenantContext(),identity.appContext(),identity.actor(),Set.of(),
                Set.of("messaging:connection:read"),List.of(new SecurityDataScope("messaging:connection",DataScopeType.ALL,null)),"catalog-reader");
    }
    @Test void connectionReaderReceivesOnlyBrokerCapabilitiesWithoutBindingPermission() throws Exception {
        mockMvc.perform(get("/api/v1/messaging/connections/catalog").header("Authorization",bearer(connectionReader())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.brokers[0].brokerType").value("KAFKA"))
                .andExpect(jsonPath("$.data.channels").isEmpty()).andExpect(jsonPath("$.data.consumers").isEmpty());
        mockMvc.perform(get("/api/v1/messaging/bindings/catalog").header("Authorization",bearer(connectionReader())))
                .andExpect(status().isForbidden());
    }
    @Test void dedicatedCatalogKeepsPrincipalAndGlobalOwnerFences() throws Exception {
        mockMvc.perform(get("/api/v1/messaging/connections/catalog")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/messaging/connections/catalog").header("Authorization",bearer(customerContext()))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/messaging/connections/catalog?scope=GLOBAL").header("Authorization",bearer(connectionReader())))
                .andExpect(status().isForbidden());
    }
}
