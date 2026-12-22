package io.saasforge.fileparsing.application.profile;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProfileRetiredSettingTest {

    private static final Instant NOW = Instant.parse("2026-10-16T00:00:00Z");
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final FileParseProfileRepository repository = mock(FileParseProfileRepository.class);
    private final FileParseProfileInstallationRepository publications = mock(FileParseProfileInstallationRepository.class);
    private final FileParseProfileDefinitionValidator validator = mock(FileParseProfileDefinitionValidator.class);
    private final FileParseProfileDefinition definition = new FileParseProfileDefinition(1L, "retention-profile", "Saved name", 1,
            "generic-handler", new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000),
            List.of(), mapper.createObjectNode().put("type", "object"), new FileParseProfileDefinition.QualityPolicy(80),
            new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7));
    private final JsonNode originalSnapshot = originalSnapshot();
    private final String originalHash = CanonicalJson.sha256Hex(originalSnapshot);
    private final FileParseProfileVersion version = FileParseProfileVersion.published(1L, definition.profileCode(), 1,
            definition.businessHandlerCode(), definition, originalHash).withProfileId(11L).withProfileVersionId(21L);

    @Test
    void repeatedPublicationRejectsRetiredSettingsWithoutRewritingTheOriginalHash() {
        when(validator.freezeImplementations(any())).thenAnswer(call -> call.getArgument(0));
        when(repository.findVersion(1L, definition.profileCode(), 1)).thenReturn(Optional.of(version));
        var publisher = new FileParseProfilePublisher(repository, validator, mapper, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> publisher.publish(definition, FileParseProfilePublication.system(1L, "registered-profile")))
                .hasMessageContaining("content hash drift");
        assertThat(version.contentHash()).isEqualTo(originalHash);
        assertThat(CanonicalJson.sha256Hex(originalSnapshot)).isEqualTo(originalHash);
    }

    @Test
    void exportRejectsRetiredSettingsEvenWhenTheirOriginalDigestIsValid() {
        var source = new FileParseProfileInstallationRepository.Publication(new FileParseProfileRepository.StoredVersion(version, 0),
                definition.displayName(), FileParseProfilePublication.system(1L, "registered-profile"), NOW, originalSnapshot);
        when(publications.findPublication(1L, definition.profileCode(), 21L)).thenReturn(Optional.of(source));
        var caller = mock(SecurityContext.class);
        when(caller.appId()).thenReturn(1L);
        when(caller.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 31L, "Admin", "INTERNAL"));
        var owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null);
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, null, true));
        var service = new FileParseProfileInstallationService(repository, publications, validator, authority,
                mock(NativeInstallationJournal.class), mapper, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.export(caller, owner, definition.profileCode(), 21L))
                .hasMessageContaining("FILE_PARSE_PROFILE_INSTALLATION_CONFLICT");
        assertThat(source.publishedSnapshot()).isEqualTo(originalSnapshot);
        assertThat(source.stored().version().contentHash()).isEqualTo(originalHash);
    }

    @Test
    void unboundNativePublicationCannotBeExportedOrQualifiedForRestoration() {
        var bare = new FileParseProfileDefinition(definition.appId(),definition.profileCode(),definition.displayName(),1,
                definition.businessHandlerCode(),definition.inputPolicy(),List.of(new FileParseProfileDefinition.StageDefinition(
                        io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN,"builtin.clean","1","local",1,false,java.util.Map.of())),
                definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy());
        var hash = CanonicalJson.sha256Hex(bare.toSnapshotJson(mapper));
        var unbound = FileParseProfileVersion.published(1L,bare.profileCode(),1,bare.businessHandlerCode(),bare,hash)
                .withProfileId(11L).withProfileVersionId(21L);
        var source = new FileParseProfileInstallationRepository.Publication(new FileParseProfileRepository.StoredVersion(unbound,0),
                bare.displayName(),FileParseProfilePublication.system(1L,"registered-profile"),NOW,bare.toSnapshotJson(mapper));
        when(publications.findPublication(1L,bare.profileCode(),21L)).thenReturn(Optional.of(source));
        var transforms = io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(mapper);
        when(validator.freezeImplementations(any())).thenAnswer(call -> transforms.freeze(call.<FileParseProfileDefinition>getArgument(0)));
        var caller = mock(SecurityContext.class);
        when(caller.appId()).thenReturn(1L); when(caller.tenantId()).thenReturn(7L);
        when(caller.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER,31L,"Admin","INTERNAL"));
        var owner = new NativeMetadataOwner(MetadataScope.APP,1L,null);
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(),any(),any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner,null,true));
        var journal = mock(NativeInstallationJournal.class);
        var service = new FileParseProfileInstallationService(repository,publications,validator,authority,journal,mapper,Clock.fixed(NOW,ZoneOffset.UTC));
        var oldRow = new FileParseProfileInstallationService.Row(21L,1,0,FileParseProfileVersion.Status.PUBLISHED,hash,
                bare.displayName(),NOW,"SYSTEM",null,"registered-profile",NOW);
        var installedRow = new FileParseProfileInstallationService.Row(22L,2,0,FileParseProfileVersion.Status.PUBLISHED,"b".repeat(64),
                bare.displayName(),NOW,"SYS_USER",31L,null,NOW);
        var desired = new FileParseProfileInstallationService.Projection(new FileParseProfileInstallationService.Root(11L,bare.profileCode(),
                bare.displayName(),bare.businessHandlerCode(),21L,io.saasforge.fileparsing.core.profile.FileParseProfile.Status.ACTIVE),List.of(),oldRow);
        var after = new FileParseProfileInstallationService.Projection(new FileParseProfileInstallationService.Root(11L,bare.profileCode(),
                bare.displayName(),bare.businessHandlerCode(),22L,io.saasforge.fileparsing.core.profile.FileParseProfile.Status.ACTIVE),List.of(),installedRow);
        var current = new FileParseProfileInstallationService.State(11L,2,null,List.of(oldRow,installedRow),after);
        var reference = new io.saasforge.metadata.installation.NativeInstallationReference(51L,1,"c".repeat(64));
        var prepared = new FileParseProfileInstallationService.Prepared(owner,reference,FileParseProfileInstallationService.Content.of(bare),1L,7L,2,"d".repeat(64));
        var key = new NativeInstallationJournal.Key("FILE_PARSE_PROFILE",owner,bare.profileCode());
        when(journal.findInstallation(key,reference,22L)).thenReturn(Optional.of(new NativeInstallationJournal.Fact(key,reference,22L,
                NativeInstallationJournal.Action.INSTALL,service.projectionJson(desired),service.projectionJson(after),service.stateDigest(current))));
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThatThrownBy(() -> service.export(caller,owner,bare.profileCode(),21L))
                        .hasMessageContaining("FILE_PARSE_PROFILE_INSTALLATION_CONFLICT"),
                () -> assertThatThrownBy(() -> service.validateRestoration(caller,prepared,22L,current,desired))
                        .hasMessageContaining("FILE_PARSE_PROFILE_INSTALLATION_CONFLICT"));
        assertThat(source.publishedSnapshot()).isEqualTo(bare.toSnapshotJson(mapper));
        assertThat(source.stored().version().stageConfig().getFirst().frozenTransform()).isNull();
    }

    private JsonNode originalSnapshot() {
        var snapshot = definition.toSnapshotJson(mapper);
        ((ObjectNode) snapshot.path("retentionPolicy")).put("candidatePayloadDaysAfterTerminal", 30);
        return snapshot;
    }
}
