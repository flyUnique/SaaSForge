package io.saasforge.app.im;

import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImIngressService;
import io.saasforge.app.im.web.ImRequestCodec;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImIdentityPort;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ImTrustedIngressTest {
    @Test void disabledRegistrationIsRejectedBeforeReadingAnyKey() {
        var channel = new ImChannel(33L,11L,22L,"opaque",ImChannelType.SIGNED_HTTP,ImChannelStatus.DISABLED,
                44L,"main","https://receiver.test/delivery",true,55L,55L,Instant.now(),Instant.now(),2);
        var configurations = mock(ImConfigurationRepository.class);
        when(configurations.findByPublicKey("opaque")).thenReturn(channel);
        var service = new ImIngressService(null,configurations,null,null,null,null,
                mock(io.saasforge.app.im.channel.ImSignedChannelKeys.class),
                new ImSignedProtocol(Clock.systemUTC()),null);
        assertThatThrownBy(() -> service.signed("opaque","0","bad",new byte[0]))
                .isInstanceOf(ImException.class).hasMessage("IM_SIGNED_CHANNEL_DENIED");
    }

    @Test void unsignedBodyNeverReachesParserOrIdentityAndNativeCannotOpenSignedRoute() {
        var channel=new ImChannel(33L,11L,22L,"opaque",ImChannelType.SIGNED_HTTP,ImChannelStatus.ACTIVE,44L,"main",
                "https://receiver.test/delivery",true,55L,55L,Instant.now(),Instant.now(),0);
        var configurations=mock(ImConfigurationRepository.class); var identities=mock(ImIdentityPort.class);
        var messages=mock(ImMessageService.class); var conversations=mock(ImConversationService.class); var queries=mock(ImUiQueries.class);
        var codec=mock(ImRequestCodec.class);
        when(configurations.findByPublicKey("opaque")).thenReturn(channel);
        when(configurations.findChannel(new ImScope(11L,22L),33L)).thenReturn(channel);
        var service=new ImIngressService(new ImApplicationPolicy(new ImScope(11L,22L)::equals),configurations,identities,
                conversations,messages,queries,ImCredentialFixture.keys(new byte[32]),new ImSignedProtocol(Clock.systemUTC()),codec);
        assertThatThrownBy(()->service.signed("opaque","0","bad","not-json".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .isInstanceOf(ImException.class);
        verifyNoInteractions(codec,identities,messages,conversations);
        assertThatThrownBy(()->service.createNative(ImIdentityAdapterTest.context(11L,22L,55L,66L),33L)).isInstanceOf(ImException.class);
        verifyNoInteractions(messages,conversations);
    }
}
