package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class FileParseDebugSourceServiceTest {
    private final byte[] bytes = pdf();
    private static byte[] pdf() {
        try(var document=new org.apache.pdfbox.pdmodel.PDDocument();var out=new java.io.ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage()); document.save(out); return out.toByteArray();
        } catch(java.io.IOException failure) { throw new IllegalStateException(failure); }
    }
    private final String hash = Sha256Digests.bytes(bytes);
    private final Scope scope = new Scope(7L, 10L);
    private final SecurityContext current = new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),
            new AppContext(10L,"app","App",0L),new SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),
            Set.of(),Set.of(),List.of(),"trace").withSessionId(90L);
    private final FileParseRequestRepository requests = mock(FileParseRequestRepository.class);
    private final FileParseArtifactRepository artifacts = mock(FileParseArtifactRepository.class);
    private final FileParseInputItemRepository inputs = mock(FileParseInputItemRepository.class);
    private final FileParseGroupRepository groups = mock(FileParseGroupRepository.class);
    private final FileParseArtifactRelationRepository relations = mock(FileParseArtifactRelationRepository.class);
    private final FileParseStageReceiptRepository receipts = mock(FileParseStageReceiptRepository.class);
    private final FileParseExecutionUnitRepository units = mock(FileParseExecutionUnitRepository.class);
    private final FileParsePreprocessUnitRepository preprocess = mock(FileParsePreprocessUnitRepository.class);
    private final FileParseDebugSourceContentPort content = mock(FileParseDebugSourceContentPort.class);
    private final FileParseDebugTargetService targets = mock(FileParseDebugTargetService.class);
    private final FileParseDebugAuthorization authorization = mock(FileParseDebugAuthorization.class);
    private FileParseDebugSourceService service() {
        return new FileParseDebugSourceService(requests, inputs, artifacts, groups, relations, receipts, units, preprocess,
                content, mock(io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort.class), targets, authorization, mock(FileParseExpectedChildPlanner.class));
    }
    private FileParseDebugSourceSelection selection() {
        return new FileParseDebugSourceSelection(100L, List.of(new FileParseDebugSourceSelection.Root(null, null,List.of(101L),List.of())));
    }
    private void seed() {
        var request = mock(FileParseRequestSnapshot.class);
        when(request.requestId()).thenReturn(100L); when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(10L);
        when(request.profileId()).thenReturn(30L); when(request.profileVersionId()).thenReturn(31L);
        when(request.businessHandlerCode()).thenReturn("target"); when(request.bizType()).thenReturn("GENERIC"); when(request.bizId()).thenReturn("source");
        when(request.inputFileCode()).thenReturn("input"); when(request.inputDigest()).thenReturn(hash);
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request));
        var input = new FileParseInputItem(102L,7L,10L,100L,null,FileParseInputSourceKind.BOUND_FILE,"input",null,null,
                "application/pdf",bytes.length,hash,null,0,FileParseInputItemState.INSPECTED,Map.of(),"SYS_USER",8L,Instant.EPOCH);
        when(inputs.findByRequestId(7L,10L,100L)).thenReturn(List.of(input));
        var artifact = new FileParseArtifact(101L,7L,10L,100L,102L,null,FileParseArtifactRole.INPUT,"input","application/pdf",bytes.length,
                hash,null,null,null,null,false,true,Map.of(),"SYS_USER",8L,null,Instant.EPOCH);
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(List.of(artifact));
        when(targets.published(current,31L)).thenReturn(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE));
        when(content.read(any())).thenReturn(new FileParseArtifactContent("input","input.pdf","application/pdf",bytes.length,hash,bytes));
    }
    @Test void originalInputOnlyBuildsRealPinsAndStableDigestWithoutReadingUnrelatedUnits() {
        seed();
        var frozen = service().prepareHttp(current,selection(),Mode.PARSE_COMPARE,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE)));
        assertThat(frozen.pinDependencies()).extracting(d -> d.kind()).containsExactlyInAnyOrder(DependencyKind.INPUT,DependencyKind.ARTIFACT,DependencyKind.PROFILE_VERSION);
        assertThat(frozen.artifacts()).extracting(FileParseArtifact::artifactId).containsExactly(101L);
        assertThat(frozen.sourceDigest()).hasSize(64);
        assertThat(service().prepareHttp(current,selection(),Mode.PARSE_COMPARE,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE))).sourceDigest()).isEqualTo(frozen.sourceDigest());
        verifyNoInteractions(units,preprocess,receipts);
    }
    @Test void inputOnlyRuleReplayFailsBeforeAnyContentRead() {
        seed();
        assertThatThrownBy(() -> service().prepareHttp(current,selection(),Mode.RULE_REPLAY,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE))))
                .hasMessageContaining("REPLAY_INPUT");
        verifyNoInteractions(content);
    }
    @Test void actualBytesCannotBorrowMetadataHash() {
        seed();
        when(content.read(any())).thenReturn(new FileParseArtifactContent("input","input.pdf","application/pdf",bytes.length,hash,new byte[bytes.length]));
        assertThatThrownBy(() -> service().prepareHttp(current,selection(),Mode.PARSE_COMPARE,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE))))
                .hasMessageContaining("CONTENT");
    }
    @Test void metadataFreshnessRequiresAnActualTransaction() {
        seed();
        var frozen = service().prepareHttp(current,selection(),Mode.PARSE_COMPARE,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE)));
        assertThatThrownBy(() -> service().requireMetadataFreshInTransaction(current,frozen,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE))))
                .hasMessageContaining("transaction");
    }
    @Test void selectedRawRequiresActualReceiptAndDoesNotLoadOtherAttempts() {
        seed();
        var json = new tools.jackson.databind.json.JsonMapper();
        var scope = new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,10L,100L);
        var artifact = artifacts.findByRequestId(7L,10L,100L).getFirst();
        var parameters = Map.<String,Object>of();
        var plan = new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("root",201L,List.of(101L),31L,"target","document.ocr-extract","1",parameters,
                io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.compute(31L,FileParseDebugCasePlanTest.PROFILE.contentHash(),"document.ocr-extract","1",parameters,
                        List.of(new io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.Source(101L,hash)),json),null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
        var result = json.createObjectNode().put("value","saved");
        var unit = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(301L,scope,plan,
                io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED,1,1,null,result,
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(result),List.of(103L),null,false);
        when(units.findByUnitCode(scope,"root")).thenReturn(Optional.of(unit));
        when(units.findArtifactProducers(scope,"root",103L)).thenReturn(List.of(unit));
        byte[] rawBytes = json.writeValueAsBytes(new io.saasforge.ocr.domain.OcrProviderResult("provider-result","document",List.of(),List.of(),List.of(),List.of()));
        var raw = new FileParseArtifact(103L,7L,10L,100L,102L,401L,FileParseArtifactRole.OCR_RAW,"raw","application/json",rawBytes.length,
                Sha256Digests.bytes(rawBytes),null,null,null,null,false,true,Map.of("sourceArtifactId","101","callIdentity","invalid"),"SYSTEM",null,"stage:401",Instant.EPOCH);
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(List.of(artifact,raw));
        var relation = new io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation(501L,7L,10L,100L,101L,103L,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.OCR_EXTRACTED_TO,0,"SYSTEM",null,"stage:401",Instant.EPOCH);
        when(relations.findByChild(7L,10L,100L,103L)).thenReturn(List.of(relation));
        var group = new io.saasforge.fileparsing.core.workspace.FileParseGroup(201L,7L,10L,100L,"group","DOCUMENT",0,
                io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED,null,Map.of(),0,"SYS_USER",8L,null,Instant.EPOCH,"SYS_USER",8L,null,Instant.EPOCH);
        when(groups.findByRequestId(7L,10L,100L)).thenReturn(List.of(group));
        when(groups.findItemsByRequestId(7L,10L,100L)).thenReturn(List.of(new io.saasforge.fileparsing.core.workspace.FileParseGroupItem(202L,7L,10L,100L,201L,101L,0,
                io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole.PAGE,"SYS_USER",8L,null,Instant.EPOCH)));
        var selection = new FileParseDebugSourceSelection(100L,List.of(new FileParseDebugSourceSelection.Root(201L,"root",List.of(101L),List.of(103L))));
        // An asserted saved raw must have a real matching receipt; a forged summary cannot make it reusable.
        assertThatThrownBy(() -> service().prepareHttp(current,selection,Mode.RULE_REPLAY,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE))))
                .hasMessageContaining("RECEIPT");
        org.mockito.Mockito.verify(units,org.mockito.Mockito.never()).findAttempts(any(),any());
    }

    @Test void originalInputContentTypeMustMatchActualMagic() {
        seed();
        byte[] invalid = "not a PDF".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var artifact = artifacts.findByRequestId(7L,10L,100L).getFirst();
        // Keep all reported metadata identical while changing MIME bytes and recomputing every reported checksum.
        var changed = new FileParseArtifact(artifact.artifactId(),7L,10L,100L,102L,null,FileParseArtifactRole.INPUT,"input","application/pdf",invalid.length,
                Sha256Digests.bytes(invalid),null,null,null,null,false,true,Map.of(),"SYS_USER",8L,null,Instant.EPOCH);
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(List.of(changed));
        when(inputs.findByRequestId(7L,10L,100L)).thenReturn(List.of(new FileParseInputItem(102L,7L,10L,100L,null,FileParseInputSourceKind.BOUND_FILE,"input",null,null,
                "application/pdf",invalid.length,Sha256Digests.bytes(invalid),null,0,FileParseInputItemState.INSPECTED,Map.of(),"SYS_USER",8L,Instant.EPOCH)));
        when(content.read(any())).thenReturn(new FileParseArtifactContent("input","input.pdf","application/pdf",invalid.length,Sha256Digests.bytes(invalid),invalid));
        assertThatThrownBy(() -> service().prepareHttp(current,selection(),Mode.PARSE_COMPARE,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE))))
                .hasMessageContaining("CONTENT_TYPE");
    }
    @Test void frozenSourceReadsOneVerifiedArtifactLazilyAndRejectsForeignIds() {
        seed();
        var service = service();
        var frozen = service.prepareHttp(current,selection(),Mode.PARSE_COMPARE,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE)));
        org.mockito.Mockito.clearInvocations(content);
        assertThat(service.readHttp(current,frozen,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE)),101L).bytes()).isEqualTo(bytes);
        org.mockito.Mockito.verify(content,org.mockito.Mockito.times(1)).read(any());
        assertThatThrownBy(() -> service.readHttp(current,frozen,List.of(FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE)),999L)).hasMessageContaining("ARTIFACT");
    }

}
