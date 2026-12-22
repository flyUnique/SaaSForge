package io.saasforge.app.im;

import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.core.ImScope;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ImUiContractTest {
    @Test void availabilityIsScopedToCurrentAuthority() {
        var policy=new ImApplicationPolicy(new ImScope(11L,22L)::equals);
        assertThat(policy.available(ImIdentityAdapterTest.context(11L,22L,33L,44L))).isTrue();
        assertThat(policy.available(ImIdentityAdapterTest.context(12L,22L,33L,44L))).isFalse();
        assertThat(new ImUiQueries.NativeChannel(99L,"Assistant",88L,"main").toString()).doesNotContain("secret","identity","session");
    }
}
