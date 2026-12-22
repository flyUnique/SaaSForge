package io.saasforge.app.im;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.im.core.ImException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ImHttpErrorContractTest {
    @Test void imErrorsUseTheUnifiedHttpContractWithoutLeakingRuntimeDetails() {
        assertThat(new ImException("IM_PERMISSION_DENIED")).isInstanceOf(ApplicationException.class);
        assertThat(((ApplicationException)(Object)new ImException("IM_PERMISSION_DENIED")).errorType()).isEqualTo(ErrorType.FORBIDDEN);
        assertThat(((ApplicationException)(Object)new ImException("IM_REQUEST_INVALID")).errorType()).isEqualTo(ErrorType.BAD_REQUEST);
        assertThat(((ApplicationException)(Object)new ImException("IM_CONCURRENT_CHANGE")).errorType()).isEqualTo(ErrorType.CONFLICT);
    }
}
