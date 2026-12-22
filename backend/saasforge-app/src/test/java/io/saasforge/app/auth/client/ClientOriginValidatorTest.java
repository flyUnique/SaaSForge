package io.saasforge.app.auth.client;

import io.saasforge.error.ApplicationException;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientOriginValidatorTest {

    private final ClientOriginValidator validator = new ClientOriginValidator();

    @Test
    void allowsConfiguredBrowserOrigin() {
        assertThatCode(() -> validator.validate(browserClient(), "https://app-b.example.com"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsAbsentOriginForBrowserClientWithConfiguredOrigins() {
        assertOriginDenied(() -> validator.validate(browserClient(), null));
    }

    @Test
    void rejectsMismatchedOriginForBrowserClientWithConfiguredOrigins() {
        assertOriginDenied(() -> validator.validate(browserClient(), "https://other.example.com"));
    }

    @Test
    void allowsMiniappWithoutOriginWhenNoOriginsAreConfigured() {
        IamAppClient miniapp = new IamAppClient(
                12L,
                1L,
                "platform",
                "Platform Console",
                "app-a-miniapp",
                "Platform Console Miniapp",
                IamAppClientType.MINIAPP,
                IamAppClientStatus.ACTIVE,
                IamAppClientStatus.ACTIVE,
                Set.of(),
                "{}"
        );

        assertThatCode(() -> validator.validate(miniapp, null)).doesNotThrowAnyException();
    }

    private static IamAppClient browserClient() {
        return new IamAppClient(
                11L,
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                "Secondary App Web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                IamAppClientStatus.ACTIVE,
                Set.of("https://app-b.example.com"),
                "{}"
        );
    }

    private static void assertOriginDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo("AUTH_CLIENT_ORIGIN_DENIED");
    }
}
