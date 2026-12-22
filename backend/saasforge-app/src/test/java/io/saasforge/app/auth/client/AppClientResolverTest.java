package io.saasforge.app.auth.client;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.error.ApplicationException;
import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.port.IamAppClientRepository;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AppClientResolverTest {

    private final IamAppClientRepository repository = mock(IamAppClientRepository.class);
    private final AuthClientProperties properties = new AuthClientProperties();
    private final AppClientResolver resolver = new AppClientResolver(
            repository, properties, new ClientOriginValidator(), new tools.jackson.databind.json.JsonMapper()
    );

    @Test
    void resolvesExplicitSecondaryAppClientAfterNormalizingCode() {
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(client(
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                Set.of("https://app-b.example.com")
        )));

        AppClientContext context = resolver.resolve(
                "  APP-B-WEB  ",
                RefreshClientType.BUSINESS_WEB,
                "https://app-b.example.com"
        );

        assertThat(context.appContext().appId()).isEqualTo(2L);
        assertThat(context.appContext().appCode()).isEqualTo("app-b");
        assertThat(context.clientCode()).isEqualTo("app-b-web");
        assertThat(context.refreshClientType()).isEqualTo(RefreshClientType.BUSINESS_WEB);
    }

    @Test
    void acceptsBusinessWebWhenExpectedTypesIncludeIt() {
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(client(
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                Set.of("http://localhost:5175")
        )));

        AppClientContext context = resolver.resolve(
                "app-b-web",
                Set.of(RefreshClientType.ADMIN_WEB, RefreshClientType.BUSINESS_WEB),
                "http://localhost:5175"
        );

        assertThat(context.appContext().appCode()).isEqualTo("app-b");
        assertThat(context.clientCode()).isEqualTo("app-b-web");
        assertThat(context.refreshClientType()).isEqualTo(RefreshClientType.BUSINESS_WEB);
    }

    @Test
    void rejectsBusinessWebWhenOnlyAdminWebIsExpected() {
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(client(
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                Set.of("http://localhost:5175")
        )));

        assertFailure(
                () -> resolver.resolve(
                        "app-b-web",
                        RefreshClientType.ADMIN_WEB,
                        "http://localhost:5175"
                ),
                "AUTH_CLIENT_TYPE_MISMATCH"
        );
    }

    @Test
    void allowsBrowserOriginAddedFromDeploymentConfiguration() {
        properties.setAdditionalAllowedOrigins(
                "app-b-web=https://app.app-b.com; platform-admin-web=https://admin.platform.example.com"
        );
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(client(
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                Set.of("http://localhost:5175")
        )));

        AppClientContext context = resolver.resolve(
                "app-b-web",
                RefreshClientType.BUSINESS_WEB,
                "https://app.app-b.com"
        );

        assertThat(context.clientCode()).isEqualTo("app-b-web");
        assertThat(context.appContext().appCode()).isEqualTo("app-b");
    }

    @Test
    void rejectsBlankClientCode() {
        assertFailure(
                () -> resolver.resolve(" ", RefreshClientType.ADMIN_WEB, null),
                "AUTH_CLIENT_REQUIRED"
        );
    }

    @Test
    void rejectsDisabledClient() {
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(client(
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.DISABLED,
                Set.of("https://app-b.example.com")
        )));

        assertFailure(
                () -> resolver.resolve(
                        "app-b-web",
                        RefreshClientType.BUSINESS_WEB,
                        "https://app-b.example.com"
                ),
                "AUTH_CLIENT_DISABLED"
        );
    }

    @Test
    void rejectsActiveClientWhenParentAppIsDisabled() {
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(new IamAppClient(
                10L,
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                "Secondary App Web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                IamAppClientStatus.DISABLED,
                Set.of("https://app-b.example.com"),
                "{}"
        )));

        assertFailure(
                () -> resolver.resolve(
                        "app-b-web",
                        RefreshClientType.BUSINESS_WEB,
                        "https://app-b.example.com"
                ),
                "AUTH_CLIENT_DISABLED"
        );
    }

    @Test
    void rejectsClientTypeThatDoesNotMatchTheEndpointFallback() {
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(client(
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                Set.of("https://app-b.example.com")
        )));

        assertFailure(
                () -> resolver.resolve(
                        "app-b-web",
                        RefreshClientType.MINIAPP,
                        "https://app-b.example.com"
                ),
                "AUTH_CLIENT_TYPE_MISMATCH"
        );
    }

    @Test
    void rejectsUnknownExplicitClientCode() {
        when(repository.findByClientCode("unknown-client")).thenReturn(Optional.empty());

        assertFailure(
                () -> resolver.resolve("unknown-client", (RefreshClientType) null, null),
                "AUTH_CLIENT_NOT_FOUND"
        );
    }

    @Test
    void retainsOnlyExplicitlyPublicScalarConfigPayloadFields() {
        when(repository.findByClientCode("app-b-web")).thenReturn(Optional.of(new IamAppClient(
                10L,
                2L,
                "app-b",
                "Secondary App",
                "app-b-web",
                "Secondary App Web",
                IamAppClientType.BUSINESS_WEB,
                IamAppClientStatus.ACTIVE,
                IamAppClientStatus.ACTIVE,
                Set.of(),
                """
                        {
                          "brandColor": "#1e40af",
                          "selfRegistration": true,
                          "accessKey": "must-not-leak",
                          "apiKey": "must-not-leak",
                          "nested": {"clientSecret": "must-not-leak"}
                        }
                        """
        )));

        AppClientContext context = resolver.resolve("app-b-web", (RefreshClientType) null, null);

        assertThat(context.config()).containsEntry("brandColor", "#1e40af");
        assertThat(context.config()).doesNotContainKeys("selfRegistration", "accessKey", "apiKey", "nested");
    }

    private static IamAppClient client(
            Long appId,
            String appCode,
            String appName,
            String clientCode,
            IamAppClientType clientType,
            IamAppClientStatus status,
            Set<String> allowedOrigins
    ) {
        return new IamAppClient(
                10L,
                appId,
                appCode,
                appName,
                clientCode,
                clientCode,
                clientType,
                status,
                IamAppClientStatus.ACTIVE,
                allowedOrigins,
                "{}"
        );
    }

    private static void assertFailure(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String errorCode) {
        assertThatThrownBy(callable)
                .isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo(errorCode);
    }
}
