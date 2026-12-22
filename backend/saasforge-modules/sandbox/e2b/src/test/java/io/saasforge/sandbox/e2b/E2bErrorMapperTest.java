package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class E2bErrorMapperTest {

    private final E2bErrorMapper mapper = new E2bErrorMapper();

    @Test
    void mapsRetryableHttpStatusToAcceptanceUnknownWithStableSafeMessage() {
        SandboxProviderOperationResult result = mapper.httpFailure(502);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        SandboxProviderOperationResult.AcceptanceUnknown unknown =
                (SandboxProviderOperationResult.AcceptanceUnknown) result;
        assertThat(unknown.error().code()).isEqualTo("SANDBOX_E2B_HTTP_502");
        assertThat(unknown.error().category()).isEqualTo(SandboxErrorCategory.ACCEPTANCE_UNKNOWN);
        assertThat(unknown.error().safeMessage()).isEqualTo("E2B HTTP provider returned status 502");
    }

    @Test
    void mapsPermanentHttpStatusToRejected() {
        SandboxProviderOperationResult result = mapper.httpFailure(401);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        SandboxProviderOperationResult.Rejected rejected = (SandboxProviderOperationResult.Rejected) result;
        assertThat(rejected.error().code()).isEqualTo("SANDBOX_E2B_HTTP_401");
        assertThat(rejected.error().category()).isEqualTo(SandboxErrorCategory.PERMANENT);
    }

    @Test
    void transportFailureNeverIncludesProviderExceptionText() {
        SandboxProviderOperationResult result = mapper.transportFailure("io test-e2b-key");

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        SandboxProviderOperationResult.AcceptanceUnknown unknown =
                (SandboxProviderOperationResult.AcceptanceUnknown) result;
        assertThat(unknown.error().code()).isEqualTo("SANDBOX_E2B_HTTP_IO_TEST_E2B_KEY");
        assertThat(unknown.error().safeMessage())
                .isEqualTo("E2B HTTP request failed before acceptance could be confirmed")
                .doesNotContain("test-e2b-key");
    }

    @Test
    void mapsUnknownMutatingFailureToAcceptanceUnknown() {
        SandboxProviderOperationResult result = mapper.failure(
                new E2bDataPlaneException("secret-bearing detail", 0, "transport_error", true), true);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        SandboxProviderOperationResult.AcceptanceUnknown unknown =
                (SandboxProviderOperationResult.AcceptanceUnknown) result;
        assertThat(unknown.error().code()).isEqualTo("SANDBOX_E2B_TRANSPORT_ERROR");
        assertThat(unknown.error().safeMessage()).doesNotContain("secret-bearing detail");
    }

    @Test
    void mapsRetryableReadFailureWithoutClaimingUnknownAcceptance() {
        SandboxProviderOperationResult result = mapper.failure(new E2bControlPlaneException(503, true), false);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        SandboxProviderOperationResult.Rejected rejected = (SandboxProviderOperationResult.Rejected) result;
        assertThat(rejected.error().category()).isEqualTo(SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT);
        assertThat(rejected.error().code()).isEqualTo("SANDBOX_E2B_HTTP_503");
    }

    @Test
    void mapsPermanentProviderFailureToRejected() {
        SandboxProviderOperationResult result = mapper.failure(
                new E2bDataPlaneException("provider detail", 400, "invalid_argument", false), true);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        SandboxProviderOperationResult.Rejected rejected = (SandboxProviderOperationResult.Rejected) result;
        assertThat(rejected.error().category()).isEqualTo(SandboxErrorCategory.PERMANENT);
        assertThat(rejected.error().code()).isEqualTo("SANDBOX_E2B_HTTP_400");
    }
}
