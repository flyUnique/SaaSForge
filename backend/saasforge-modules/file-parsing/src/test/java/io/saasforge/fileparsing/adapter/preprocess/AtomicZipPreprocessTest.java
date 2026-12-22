package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AtomicZipPreprocessTest {
    private final ZipMemberPreprocessOperation operation=new ZipMemberPreprocessOperation(new FileParseZipInspector());
    @Test void theNativeOperationRejectsAFileDeclaredAsAnotherContentType() throws Exception {
        var input=new FileParsePreprocessOperation.Input(archive("first.txt","second.txt"),"application/pdf",null);
        assertThatThrownBy(() -> operation.executeAdmitted(input,Map.of("memberOrder",0))).hasMessageContaining("FILE_PARSE_ARCHIVE_INPUT_INVALID");
    }
    @Test void aBadLaterMemberCannotReturnAnApparentlySuccessfulFirstMember() throws Exception {
        var input=new FileParsePreprocessOperation.Input(archive("first.txt","../unsafe.txt"),"application/zip",null);
        assertThatThrownBy(() -> operation.executeAdmitted(input,Map.of("memberOrder",0)))
                .isInstanceOf(io.saasforge.fileparsing.adapter.capability.FileParseInputRejectedException.class);
    }
    @Test void reverseMemberExecutionKeepsTheOriginalOrderAndWholeArchiveBudget() throws Exception {
        var input=new FileParsePreprocessOperation.Input(archive("first.txt","second.txt"),"application/zip",null);
        assertThat(operation.executeAdmitted(input,Map.of("memberOrder",1)).metadata()).containsEntry("memberOrder",1).containsEntry("memberPath","second.txt");
        assertThat(operation.executeAdmitted(input,Map.of("memberOrder",0)).metadata()).containsEntry("memberOrder",0).containsEntry("memberPath","first.txt");
        assertThatThrownBy(() -> operation.executeAdmitted(input,Map.of("memberOrder",0,"maxTotalBytes",1)))
                .isInstanceOf(io.saasforge.fileparsing.adapter.capability.FileParseInputRejectedException.class);
    }
    @Test void theActualArchiveInspectorUsesTheReducedTypePolicyForEveryMember() throws Exception {
        var input=new FileParsePreprocessOperation.Input(archive("first.txt","second.txt"),"application/zip",null);
        assertThat(operation.executeAdmitted(input,Map.of("memberOrder",0,"allowedContentTypes",java.util.List.of("text/plain"))).contentType()).isEqualTo("text/plain");
        assertThatThrownBy(()->operation.executeAdmitted(input,Map.of("memberOrder",0,"allowedContentTypes",java.util.List.of("image/png"))))
                .isInstanceOf(io.saasforge.fileparsing.adapter.capability.FileParseInputRejectedException.class);
    }
    private static byte[] archive(String... names) throws Exception {
        try(var bytes=new ByteArrayOutputStream();var zip=new ZipOutputStream(bytes)) {
            for(String name:names) {zip.putNextEntry(new ZipEntry(name));zip.write("controlled text".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();}
            zip.finish();return bytes.toByteArray();
        }
    }
}
