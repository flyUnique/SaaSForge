package io.saasforge.app.im;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImIngressService;
import io.saasforge.app.im.web.ImRequests;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImReadinessTest {
    @Test void activeTenantAppCannotAcceptNativeInputWithoutLiveExecutionDependencies() {
        var ready=new AtomicBoolean();
        var policy=new ImApplicationPolicy(new ImScope(11L,22L)::equals,ready::get);
        var actor=ImIdentityAdapterTest.context(11L,22L,33L,44L);
        assertThat(policy.available(actor)).isFalse();
        var ingress=new ImIngressService(policy,null,null,null,null,null,null,null,null);
        assertThatThrownBy(()->ingress.nativeMessage(actor,55L,new ImRequests.Send("key",ImContent.text("input"),ImVisibility.RECIPIENT,null)))
                .isInstanceOf(ImException.class).hasMessage("IM_FEATURE_UNAVAILABLE");
        ready.set(true);
        assertThat(policy.available(actor)).isTrue();
        policy.requireSend(actor);
        assertThat(policy.available(ImIdentityAdapterTest.context(12L,22L,33L,44L))).isFalse();
    }
}
