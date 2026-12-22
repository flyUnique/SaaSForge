package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.profile.FileParseProfilePublisher;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

/** Service delegation only; current publication and dual-App isolation use the application persistence smoke. */
class FileParseDebugDemoProfileServiceTest {
    @Test
    void publishesCurrentDefinitionWithTrustedAppAndUserActor() {
        var publisher = mock(FileParseProfilePublisher.class);
        var version = mock(FileParseProfileVersion.class);
        when(version.versionNo()).thenReturn(12);
        when(version.profileVersionId()).thenReturn(1000L);
        when(version.status()).thenReturn(FileParseProfileVersion.Status.PUBLISHED);
        when(publisher.publish(any(), any())).thenReturn(version);
        var service = new FileParseDebugDemoProfileService(new FileParseDebugDemoProfileDefinitionFactory(), publisher);
        var view = service.ensureDemoProfile(context(9L));
        var definition = ArgumentCaptor.forClass(FileParseProfileDefinition.class);
        var publication = ArgumentCaptor.forClass(FileParseProfilePublication.class);
        verify(publisher).publish(definition.capture(), publication.capture());
        assertThat(definition.getValue().appId()).isEqualTo(9L);
        assertThat(definition.getValue().versionNo()).isEqualTo(12);
        assertThat(publication.getValue().appId()).isEqualTo(9L);
        assertThat(publication.getValue().actorId()).isEqualTo(501L);
        assertThat(publication.getValue().actorType().name()).isEqualTo("SYS_USER");
        assertThat(view.profileVersionId()).isEqualTo(1000L);
        assertThat(view.versionNo()).isEqualTo(12);
        assertThat(view.status()).isEqualTo("PUBLISHED");
    }

    @Test
    void buildsEachPublicationFromItsOwnTrustedApp() {
        var publisher = mock(FileParseProfilePublisher.class);
        var version = mock(FileParseProfileVersion.class);
        when(version.versionNo()).thenReturn(12);
        when(version.profileVersionId()).thenReturn(1000L);
        when(version.status()).thenReturn(FileParseProfileVersion.Status.PUBLISHED);
        when(publisher.publish(any(), any())).thenReturn(version);
        var service = new FileParseDebugDemoProfileService(new FileParseDebugDemoProfileDefinitionFactory(), publisher);
        service.ensureDemoProfile(context(9L)); service.ensureDemoProfile(context(10L));
        var definitions = ArgumentCaptor.forClass(FileParseProfileDefinition.class);
        var publications = ArgumentCaptor.forClass(FileParseProfilePublication.class);
        verify(publisher, times(2)).publish(definitions.capture(), publications.capture());
        assertThat(definitions.getAllValues()).extracting(FileParseProfileDefinition::appId).containsExactly(9L, 10L);
        assertThat(publications.getAllValues()).extracting(FileParseProfilePublication::appId).containsExactly(9L, 10L);
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(new TenantContext(7L, "tenant-7", "ORG", "Tenant 7", 0L),
                new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("admin"), Set.of("file-parsing:request:debug"), List.of(), "trace-1").withSessionId(9001L);
    }
}
