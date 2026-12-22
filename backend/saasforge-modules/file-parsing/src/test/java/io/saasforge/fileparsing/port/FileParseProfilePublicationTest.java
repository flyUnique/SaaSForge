package io.saasforge.fileparsing.port;

import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseProfilePublicationTest {
    @Test
    void userPublicationUsesTrustedAppAndRegisteredActor() {
        for (long appId : List.of(11L, 22L)) {
            SecurityContext context = new SecurityContext(
                    new TenantContext(7L, "tenant", "ORG", "Tenant", 1L),
                    new AppContext(appId, "app-" + appId, "App", 1L),
                    new SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                    Set.of(), Set.of(), List.of(), "publication-test").withSessionId(9001L);

            assertThat(FileParseProfilePublication.user(context))
                    .isEqualTo(new FileParseProfilePublication(appId, PrincipalType.SYS_USER, 501L, null));
        }
    }

    @Test
    void systemPublicationRequiresAnExplicitSourceAndNoInventedActor() {
        assertThat(FileParseProfilePublication.system(11L, "profile-bootstrap:11:invoice:1"))
                .satisfies(publication -> {
                    assertThat(publication.actorId()).isNull();
                    assertThat(publication.executionReference()).isEqualTo("profile-bootstrap:11:invoice:1");
                });
        assertThatThrownBy(() -> FileParseProfilePublication.system(11L, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseProfilePublication(11L, PrincipalType.SYSTEM, 0L, "job:1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseProfilePublication(11L, PrincipalType.CUSTOMER, 501L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseProfilePublication(11L, PrincipalType.SYS_USER, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
