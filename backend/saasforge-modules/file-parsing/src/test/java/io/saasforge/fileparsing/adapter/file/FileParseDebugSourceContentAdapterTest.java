package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;

class FileParseDebugSourceContentAdapterTest {
    @Test void usesOriginalBindingButActualDebugExecutionOriginAndHonorsFileRejection() {
        var files = mock(FileApplicationService.class); var apps = mock(AppContextResolver.class);
        var app = new AppContext(10L,"app","App",0L); when(apps.requireAppContext(10L)).thenReturn(app);
        var artifact = new FileParseArtifact(101L,7L,10L,100L,102L,null,FileParseArtifactRole.INPUT,"file","application/pdf",1L,"a".repeat(64),0,"1",null,null,true,true,Map.of(),"SYS_USER",8L,null,Instant.EPOCH);
        var command = new FileParseDebugSourceContentPort.Read(new Scope(7L,10L),9L,"debug:run-case:501",artifact);
        var binding = new ExpectedFileBinding("FILE_PARSE_REQUEST","100","INPUT");
        var describe = new DescribeInternalFileCommand(7L,InternalFileReference.fileCode("file"),binding,app);
        var read = new ReadInternalFileContentCommand(7L,"file","file-parse-debug-source",Set.of("application/pdf"),binding);
        var origin = new InternalFileExecutionContext(app,"debug:run-case:501");
        when(files.describeInternalFile(describe)).thenReturn(new InternalFileDescriptor("file","safe.pdf","application/pdf",1L,"a".repeat(64)));
        when(files.readInternalContent(read,origin)).thenReturn(new InternalFileContent("file","safe.pdf","application/pdf",1L,"a".repeat(64),new byte[]{1}));
        var adapter = new FileParseDebugSourceContentAdapter(files,apps);
        assertThat(adapter.read(command).bytes()).containsExactly((byte)1);
        verify(files).readInternalContent(read,origin);
        org.mockito.Mockito.clearInvocations(files);
        when(files.describeInternalFile(describe)).thenThrow(new IllegalArgumentException("FILE_UNAVAILABLE"));
        assertThatThrownBy(() -> adapter.read(command)).hasMessage("FILE_UNAVAILABLE");
        verify(files,never()).readInternalContent(any(),any());
    }
}
