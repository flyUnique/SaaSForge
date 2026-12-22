package io.saasforge.app.im;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.im.web.ImRequests;
import io.saasforge.app.im.web.ImRequestCodec;
import io.saasforge.app.im.channel.ImDestinationPolicy;
import io.saasforge.im.core.ImException;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImIngressContractTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final ImRequestCodec codec = new ImRequestCodec();
    @Test
    void nativeDtosNeverAcceptRoutingScopeIdentityOrActionOverrides() throws Exception {
        for (String field : new String[]{"appId", "tenantId", "actorId", "sessionId", "externalBindingId", "externalConversationKey"}) {
            var body = json.createObjectNode().put("channelId", "501").put(field, "701");
            assertThatThrownBy(() -> codec.read(body, ImRequests.CreateConversation.class)).isInstanceOf(ImException.class);
        }
        assertThat(codec.read(json.readTree("{\"channelId\":\"501\"}"), ImRequests.CreateConversation.class).channelId()).isEqualTo("501");
        assertThatThrownBy(() -> codec.read(json.readTree("{\"channelId\":501}"), ImRequests.CreateConversation.class)).isInstanceOf(ImException.class);
    }
    @Test
    void destinationRequiresApprovedHttpsOriginAndPublicResolvedAddresses() throws Exception {
        var denied = new ImDestinationPolicy(Set.of("https://receiver.example:443"), host -> new InetAddress[]{InetAddress.getByName("127.0.0.1")});
        assertThatThrownBy(() -> denied.approve("https://receiver.example/im")).isInstanceOf(ImException.class);
        var allowed = new ImDestinationPolicy(Set.of("https://receiver.example:443"), host -> new InetAddress[]{InetAddress.getByName("8.8.8.8")});
        assertThat(allowed.approve("https://receiver.example/im").addresses()).hasSize(1);
        assertThatThrownBy(() -> allowed.approve("http://receiver.example/im")).isInstanceOf(ImException.class);
        assertThatThrownBy(() -> allowed.approve("https://other.example/im")).isInstanceOf(ImException.class);
        assertThatThrownBy(() -> allowed.approve("https://user@receiver.example/im")).isInstanceOf(ImException.class);
    }
}
