package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.domain.exceptions.InvalidArgumentException;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OpenSandboxErrorMapperTest {

    private final OpenSandboxErrorMapper mapper = new OpenSandboxErrorMapper();

    @Test
    void validationFailureIsPermanentBeforeDispatch() {
        var error = mapper.map(new InvalidArgumentException(), false);

        assertThat(error.category()).isEqualTo(SandboxErrorCategory.PERMANENT);
        assertThat(error.retryableBeforeAccept()).isFalse();
    }

    @Test
    void transportFailureAfterDispatchHasUnknownAcceptance() {
        var error = mapper.map(new RuntimeException("timeout"), true);

        assertThat(error.category()).isEqualTo(SandboxErrorCategory.ACCEPTANCE_UNKNOWN);
        assertThat(error.retryableBeforeAccept()).isFalse();
    }
}
