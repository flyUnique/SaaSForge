package io.saasforge.app.web.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.web.security.AuthenticationInterceptor;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthWebMvcConfigurationTest {

    @Test
    void passesAutoConfiguredWritebackTokenClassifierInstanceToWebInterceptor() {
        AsyncJobWritebackTokenClassifier classifier = mock(AsyncJobWritebackTokenClassifier.class);
        AuthWebMvcConfiguration configuration = new AuthWebMvcConfiguration(
                mock(AuthTokenService.class),
                provider(null),
                provider(null),
                provider(null),
                provider(null),
                provider(classifier),
                provider(null),
                provider(null),
                new tools.jackson.databind.json.JsonMapper(),
                Clock.systemUTC()
        );

        AuthenticationInterceptor interceptor = (AuthenticationInterceptor) ReflectionTestUtils.getField(
                configuration,
                "authenticationInterceptor"
        );

        assertThat(ReflectionTestUtils.getField(interceptor, "tokenClassifier")).isSameAs(classifier);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        when(provider.getIfAvailable(any())).thenReturn(value);
        return provider;
    }
}
