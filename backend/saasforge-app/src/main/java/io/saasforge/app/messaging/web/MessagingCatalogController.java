package io.saasforge.app.messaging.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.MessagingBrokerCapabilities;
import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.MessagingHandlerDefinition;
import io.saasforge.messaging.core.config.service.MessagingConfigurationAccess;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@RestController
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MessagingCatalogController {
    private final ObjectProvider<MessagingChannelDefinition> channels;
    private final ObjectProvider<MessageHandler> handlers;
    private final ObjectProvider<BrokerClientFactory> brokers;
    public MessagingCatalogController(ObjectProvider<MessagingChannelDefinition> channels,ObjectProvider<MessageHandler> handlers,ObjectProvider<BrokerClientFactory> brokers) {
        this.channels=channels;this.handlers=handlers;this.brokers=brokers;
    }
    @GetMapping("/api/v1/messaging/connections/catalog")
    @RequirePermission(permissionCode="messaging:connection:read",resourceCode="messaging:connection",scope=DataScopeType.ALL)
    public WebResponse<CatalogView> connections(@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query);MessagingConfigurationAccess.require(SecurityContextHolder.requireContext(),owner,"connection","read");
        return WebResponse.success(new CatalogView(List.of(),List.of(),brokerViews()));
    }
    @GetMapping("/api/v1/messaging/bindings/catalog")
    @RequirePermission(permissionCode="messaging:binding:read",resourceCode="messaging:binding",scope=DataScopeType.ALL)
    public WebResponse<CatalogView> catalog(@RequestParam Map<String,String> query) {
        var owner=MessagingWebSupport.owner(query);MessagingConfigurationAccess.require(SecurityContextHolder.requireContext(),owner,"binding","read");
        return WebResponse.success(new CatalogView(channels.stream().sorted(Comparator.comparing(MessagingChannelDefinition::code)).toList(),
                handlers.stream().map(handler -> new MessagingHandlerDefinition(handler.consumerCode(),handler.channelCode())).sorted(Comparator.comparing(MessagingHandlerDefinition::consumerCode)).toList(),
                brokerViews()));
    }
    private List<BrokerView> brokerViews() {
        return brokers.stream().map(factory -> new BrokerView(factory.brokerType(),factory.capabilities().orElse(null)))
                .sorted(Comparator.comparing(view -> view.brokerType().name())).toList();
    }
    public record CatalogView(List<MessagingChannelDefinition> channels,List<MessagingHandlerDefinition> consumers,List<BrokerView> brokers) { }
    public record BrokerView(MessageBrokerType brokerType,MessagingBrokerCapabilities capabilities) { }
}
