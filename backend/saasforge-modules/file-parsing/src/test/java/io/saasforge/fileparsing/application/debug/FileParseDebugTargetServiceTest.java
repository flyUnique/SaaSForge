package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugTargetServiceTest {
    private final JsonMapper json = new JsonMapper();
    private final FileParseProfileRepository repository = mock(FileParseProfileRepository.class);
    private final FileParseProfileDefinitionValidator validator = mock(FileParseProfileDefinitionValidator.class);
    private final FileParseDebugTargetService service = new FileParseDebugTargetService(repository, validator);
    private final FileParseProfileDefinition definition = new FileParseProfileDefinition(10L,"target","Target",1,"handler",
            new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),1000,2,1000), List.of(),json.createObjectNode(),
            new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(false),
            new FileParseProfileDefinition.RetentionPolicy(1));
    private final String hash = CanonicalJson.sha256Hex(definition.toSnapshotJson(json));

    @Test void exactPublishedVersionDoesNotFollowHeadAndDetectsWithdrawalOrContentDrift() {
        setup(FileParseProfileVersion.Status.PUBLISHED,9L,4);
        var frozen = service.published(context(10L,9L),31L);
        assertThat(frozen.kind()).isEqualTo(FileParseDebugTarget.Kind.PUBLISHED);
        assertThat(frozen.versionId()).isEqualTo(31L);
        assertThat(frozen.authorId()).isNull();
        service.revalidate(context(10L,9L),frozen);
        when(repository.findProfile(10L,"target")).thenReturn(Optional.of(profile(FileParseProfile.Status.DISABLED)));
        assertThatThrownBy(() -> service.revalidate(context(10L,9L),frozen)).hasMessageContaining("TARGET");
        setup(FileParseProfileVersion.Status.PUBLISHED,9L,4);
        when(repository.findHistoryVersion(10L,30L,"target",31L)).thenReturn(Optional.of(new FileParseProfileRepository.HistoryVersion(
                version(FileParseProfileVersion.Status.PUBLISHED),4,"SYS_USER",9L,Instant.EPOCH,json.createObjectNode())));
        assertThatThrownBy(() -> service.revalidate(context(10L,9L),frozen)).hasMessageContaining("TARGET");
    }

    @Test void publishedTargetRejectsRetiredContentEvenWithAValidOriginalDigest() {
        setup(FileParseProfileVersion.Status.PUBLISHED,9L,4);
        var retired = definition.toSnapshotJson(json);
        ((tools.jackson.databind.node.ObjectNode) retired.get("retentionPolicy")).put("candidatePayloadDaysAfterTerminal",30);
        var current = version(FileParseProfileVersion.Status.PUBLISHED);
        var old = new FileParseProfileVersion(current.profileVersionId(),current.profileId(),current.appId(),current.profileCode(),
                current.versionNo(),current.businessHandlerCode(),current.status(),current.inputPolicy(),current.stageConfig(),
                current.outputSchema(),current.qualityPolicy(),current.reviewPolicy(),current.retentionPolicy(),CanonicalJson.sha256Hex(retired));
        when(repository.findVersionById(10L,31L)).thenReturn(Optional.of(old));
        when(repository.findHistoryVersion(10L,30L,"target",31L)).thenReturn(Optional.of(new FileParseProfileRepository.HistoryVersion(
                old,4,"SYS_USER",9L,Instant.EPOCH,retired)));
        assertThatThrownBy(() -> service.published(context(10L,9L),31L)).hasMessageContaining("TARGET");
    }

    @Test void draftUsesTrustedAuthorCasAndIndependentImmutableContentAfterEditorChanges() {
        setup(FileParseProfileVersion.Status.DRAFT,9L,4);
        var frozen = service.draft(context(10L,9L),31L,4,hash);
        assertThat(frozen.kind()).isEqualTo(FileParseDebugTarget.Kind.DRAFT_SNAPSHOT);
        assertThat(frozen.authorId()).isEqualTo(9L);
        assertThat(frozen.rowVersion()).isEqualTo(4);
        assertThat(frozen.definition()).isEqualTo(definition);
        when(repository.findVersionById(10L,31L)).thenReturn(Optional.empty());
        when(repository.findHistoryVersion(10L,30L,"target",31L)).thenReturn(Optional.empty());
        service.revalidate(context(10L,9L),frozen);
        assertThatThrownBy(() -> service.revalidatePrepared(context(10L,9L),frozen)).hasMessageContaining("TARGET");
        assertThat(frozen.digest()).isEqualTo(json.treeToValue(json.valueToTree(frozen),FileParseDebugTarget.class).digest());
        assertThatThrownBy(() -> service.revalidate(context(10L,11L),frozen)).hasMessageContaining("TARGET");
        setup(FileParseProfileVersion.Status.DRAFT,9L,4);
        assertThatThrownBy(() -> service.draft(context(10L,9L),31L,3,hash)).hasMessageContaining("TARGET");
        assertThatThrownBy(() -> service.draft(context(10L,11L),31L,4,hash)).hasMessageContaining("TARGET");
        assertThatThrownBy(() -> service.draft(context(10L,9L),31L,4,"f".repeat(64))).hasMessageContaining("TARGET");
    }

    @Test void anotherAppOrDraftPretendingToBePublishedIsRejected() {
        setup(FileParseProfileVersion.Status.DRAFT,9L,4);
        assertThatThrownBy(() -> service.published(context(10L,9L),31L)).hasMessageContaining("TARGET");
        when(repository.findVersionById(20L,31L)).thenReturn(Optional.of(version(FileParseProfileVersion.Status.DRAFT)));
        assertThatThrownBy(() -> service.draft(context(20L,9L),31L,4,hash)).hasMessageContaining("TARGET");
    }

    @Test void publishedTargetCannotRebindAnUnfrozenPublication() {
        unboundTarget(FileParseProfileVersion.Status.PUBLISHED);
        assertThatThrownBy(() -> service.published(context(10L,9L),31L)).hasMessageContaining("TARGET");
    }

    @Test void draftAuthorInputStillFreezesItsTransformForAnIndependentSnapshot() {
        var original = unboundTarget(FileParseProfileVersion.Status.DRAFT);
        var snapshot = service.draft(context(10L,9L),31L,4,CanonicalJson.sha256Hex(original.toSnapshotJson(json)));
        assertThat(original.stages().getFirst().frozenTransform()).isNull();
        assertThat(snapshot.definition().stages().getFirst().frozenTransform()).isNotNull();
        assertThat(snapshot.originalContentHash()).isEqualTo(CanonicalJson.sha256Hex(original.toSnapshotJson(json)));
        service.revalidate(context(10L,9L),snapshot);
    }

    @Test void historicalPublishedContentRemainsReadableAfterImplementationChangesButCannotBeExecuted() {
        setup(FileParseProfileVersion.Status.PUBLISHED,9L,4);
        var frozen = service.published(context(10L,9L),31L);
        org.mockito.Mockito.doThrow(new IllegalArgumentException("supplied frozen flow differs from server dependencies"))
                .when(validator).validate(any());
        service.revalidateHistorical(context(10L,9L),frozen);
        assertThat(service.publishedHistorical(context(10L,9L),31L)).isEqualTo(frozen);
        assertThatThrownBy(() -> service.revalidate(context(10L,9L),frozen)).hasMessageContaining("supplied frozen flow");
        assertThatThrownBy(() -> service.published(context(10L,9L),31L)).hasMessageContaining("supplied frozen flow");
        var tampered = new FileParseDebugTarget(frozen.kind(),frozen.profileId(),frozen.versionId(),frozen.rowVersion(),null,
                frozen.originalContentHash(),new FileParseProfileDefinition(definition.appId(),definition.profileCode(),"Tampered",definition.versionNo(),
                definition.businessHandlerCode(),definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy()));
        assertThatThrownBy(() -> service.revalidateHistorical(context(10L,9L),tampered)).hasMessageContaining("TARGET");
        when(repository.findHistoryVersion(10L,30L,"target",31L)).thenReturn(Optional.of(new FileParseProfileRepository.HistoryVersion(
                version(FileParseProfileVersion.Status.PUBLISHED),4,"SYS_USER",9L,Instant.EPOCH,json.createObjectNode())));
        assertThatThrownBy(() -> service.revalidateHistorical(context(10L,9L),frozen)).hasMessageContaining("TARGET");
    }

    @Test void historicalDraftNeverFollowsMutableEditorAndStillRequiresItsOriginalAuthorAndEnabledProfile() {
        setup(FileParseProfileVersion.Status.DRAFT,9L,4);
        var frozen = service.draft(context(10L,9L),31L,4,hash);
        when(repository.findVersionById(10L,31L)).thenReturn(Optional.empty());
        when(repository.findHistoryVersion(10L,30L,"target",31L)).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new IllegalArgumentException("supplied frozen flow differs from server dependencies"))
                .when(validator).validate(any());
        service.revalidateHistorical(context(10L,9L),frozen);
        assertThatThrownBy(() -> service.revalidate(context(10L,9L),frozen)).hasMessageContaining("supplied frozen flow");
        assertThatThrownBy(() -> service.revalidateHistorical(context(10L,11L),frozen)).hasMessageContaining("TARGET");
        assertThatThrownBy(() -> service.revalidateHistorical(context(20L,9L),frozen)).hasMessageContaining("TARGET");
        when(repository.findProfile(10L,"target")).thenReturn(Optional.of(profile(FileParseProfile.Status.WITHDRAWN)));
        assertThatThrownBy(() -> service.revalidateHistorical(context(10L,9L),frozen)).hasMessageContaining("TARGET");
    }

    private FileParseProfileDefinition unboundTarget(FileParseProfileVersion.Status status) {
        var bare = new FileParseProfileDefinition(definition.appId(),definition.profileCode(),definition.displayName(),1,
                definition.businessHandlerCode(),definition.inputPolicy(),List.of(new FileParseProfileDefinition.StageDefinition(
                        io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN,"builtin.clean","1","local",1,false,java.util.Map.of())),
                definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy());
        var version = new FileParseProfileVersion(31L,30L,10L,"target",1,"handler",status,bare.inputPolicy(),bare.stages(),
                bare.outputSchema(),bare.qualityPolicy(),bare.reviewPolicy(),bare.retentionPolicy(),CanonicalJson.sha256Hex(bare.toSnapshotJson(json)));
        when(repository.findVersionById(10L,31L)).thenReturn(Optional.of(version));
        when(repository.findProfile(10L,"target")).thenReturn(Optional.of(profile(FileParseProfile.Status.ACTIVE)));
        when(repository.findHistoryVersion(10L,30L,"target",31L)).thenReturn(Optional.of(new FileParseProfileRepository.HistoryVersion(
                version,4,"SYS_USER",9L,Instant.EPOCH,status == FileParseProfileVersion.Status.PUBLISHED ? bare.toSnapshotJson(json) : null)));
        var transforms = io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(json);
        when(validator.freezeImplementations(any())).thenAnswer(call -> transforms.freeze(call.<FileParseProfileDefinition>getArgument(0)));
        return bare;
    }

    private void setup(FileParseProfileVersion.Status status,long author,long cas) {
        when(validator.freezeImplementations(any())).thenAnswer(call -> call.getArgument(0));
        when(repository.findVersionById(10L,31L)).thenReturn(Optional.of(version(status)));
        when(repository.findProfile(10L,"target")).thenReturn(Optional.of(profile(FileParseProfile.Status.ACTIVE)));
        when(repository.findHistoryVersion(10L,30L,"target",31L)).thenReturn(Optional.of(new FileParseProfileRepository.HistoryVersion(
                version(status),cas,"SYS_USER",author,Instant.EPOCH,status == FileParseProfileVersion.Status.PUBLISHED ? definition.toSnapshotJson(json) : null)));
    }
    private FileParseProfileVersion version(FileParseProfileVersion.Status status) {
        return new FileParseProfileVersion(31L,30L,10L,"target",1,"handler",status,definition.inputPolicy(),definition.stages(),
                definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),hash);
    }
    private FileParseProfile profile(FileParseProfile.Status status) {
        return new FileParseProfile(30L,10L,"target","Target","handler",999L,status);
    }
    private SecurityContext context(long app,long actor) {
        return new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(app,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,actor,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
    }
}
