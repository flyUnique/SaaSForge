package io.saasforge.app.security;

import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IamAppContextResolverTest {

    private final IamAppRepository repository = mock(IamAppRepository.class);
    private final IamAppContextResolver resolver = new IamAppContextResolver(repository);

    @Test
    void resolvesActiveIamAppById() {
        when(repository.findByIds(List.of(42L)))
                .thenReturn(List.of(new IamApp(42L, "app-b", "Secondary App", "ACTIVE")));

        AppContext context = resolver.requireAppContext(42L);

        assertThat(context.appId()).isEqualTo(42L);
        assertThat(context.appCode()).isEqualTo("app-b");
        assertThat(context.appName()).isEqualTo("Secondary App");
        assertThat(context.appVersion()).isZero();
        verify(repository).findByIds(List.of(42L));
    }

    @Test
    void rejectsInactiveIamApp() {
        when(repository.findByIds(List.of(42L)))
                .thenReturn(List.of(new IamApp(42L, "app-b", "Secondary App", "DISABLED")));

        assertThatThrownBy(() -> resolver.requireAppContext(42L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("42");
    }
}
