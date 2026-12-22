package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugMedia;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugMediaTest {
    @Test void everySupportedArchiveMemberMimeHasItsOwnClosedRole() {
        for(String type:java.util.List.of("application/pdf","image/jpeg","image/png","image/webp","text/plain","application/json","text/csv"))
            assertThat(Role.input(type).contentType()).isEqualTo(type);
        assertThatThrownBy(() -> Role.input("application/octet-stream")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void copiedArchiveImageHasItsOwnFrameWithoutInventingAnAffineMappingToTheZip() {
        var media=new FileParseDebugMedia("image/png",10,20,new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.SELF_FILE,null,null));
        media.requireCompatible(Role.INPUT_PNG,null);
        assertThat(media.coordinateFileId(901L)).isEqualTo(901L);
        var frame=media.childFrame(901L);
        assertThat(frame.kind()).isEqualTo(FileParseDebugMedia.FrameKind.NATIVE_FILE);assertThat(frame.fileId()).isEqualTo(901L);
        var child=new FileParseDebugMedia("image/png",5,10,frame);
        child.requireCompatible(Role.INPUT_PNG,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(10,20,5,10));
        assertThat(child.coordinateFileId(902L)).isEqualTo(901L);
    }
    @Test void originalOcrRawRetainsItsActualInputGeometryWithoutClaimingTheJsonBodyIsAnImage() {
        var geometry=io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(10,20,5,10);
        var media=FileParseDebugMedia.from(Role.OCR_RAW,geometry);
        media.requireCompatible(Role.OCR_RAW,geometry);
        assertThat(media.contentType()).isEqualTo("application/json");assertThat(media.frame()).isNull();
    }
    @Test void frameAndMimeInconsistenciesFailClosed() {
        assertThatThrownBy(() -> new FileParseDebugMedia("image/png",10,null,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseDebugMedia("application/pdf",10,20,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.NATIVE_FILE,null,null)).isInstanceOf(IllegalArgumentException.class);
        var media=new FileParseDebugMedia("text/csv",null,null,null);
        assertThatThrownBy(() -> media.requireCompatible(Role.INPUT_TEXT,null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void ordinaryDerivedFrameRequiresAnActualParentWithoutInventingAFlowAttempt() {
        var frame=new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.NATIVE_FILE,700L,null);
        var media=new FileParseDebugMedia("image/png",5,10,frame);
        assertThat(derived(900L,media).flowAttemptId()).isNull();
        assertThat(derived(900L,media).parentTechnicalFileId()).isEqualTo(900L);
        assertThatThrownBy(()->derived(null,media)).hasMessage("DEBUG_TECHNICAL_FLOW_ORIGIN_REQUIRED");
    }
    private io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile derived(Long parent,FileParseDebugMedia media) {
        String hash="a".repeat(64);
        return new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile(1000L,
                new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,21L),100L,101L,
                io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,hash,"root","extract",hash,hash,400L,401L,hash,hash,
                Role.INPUT_PNG,parent,1001L,"test-file",hash,10,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(10,20,5,10),
                "actual-execution",java.time.Instant.parse("2026-11-02T00:00:00Z"),null,null,null,media);
    }

}
