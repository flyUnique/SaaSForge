package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseVerifiedAiMediaTest {
    @Test void refreshedTransportHasSameSemanticIdentityButRevokedBindingOrChangedSourceIsRejected() {
        var files=mock(FileApplicationService.class); var artifacts=mock(FileParseArtifactRepository.class);
        var source=source(); var artifact=source.orderedArtifacts().getFirst();
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(List.of(artifact));
        when(files.describeInternalFile(any())).thenAnswer(invocation -> {
            io.saasforge.file.application.DescribeInternalFileCommand command=invocation.getArgument(0);
            assertThat(command.tenantId()).isEqualTo(7L); assertThat(command.appContext().appId()).isEqualTo(10L);
            assertThat(command.expectedBinding().bizId()).isEqualTo("100");
            return new InternalFileDescriptor("page", "page.png", "image/png", 10L,"a".repeat(64));
        });
        var first=FileParseVerifiedAiMedia.create(source,messages("one"),artifacts,files);
        var second=FileParseVerifiedAiMedia.create(source,messages("two"),artifacts,files);
        assertThat(first.semanticMessages()).isEqualTo(second.semanticMessages());
        assertThatThrownBy(() -> second.verifier().verify(source.context(),99L,URI.create("https://files.test/page?sign=forged")))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.doThrow(new IllegalArgumentException("binding revoked")).when(files).describeInternalFile(any());
        assertThatThrownBy(() -> second.verifier().verify(source.context(),99L,URI.create("https://files.test/page?sign=two"))).hasMessage("binding revoked");
        when(artifacts.findByRequestId(7L,10L,100L)).thenReturn(List.of());
        assertThatThrownBy(() -> second.verifier().verify(source.context(),99L,URI.create("https://files.test/page?sign=two"))).hasMessage("AI media source unavailable");
    }
    private static List<AiMessage> messages(String signature) {
        return List.of(new AiMessage(AiMessageRole.USER,List.of(AiContentPart.text("hello"),AiContentPart.imageUrl(URI.create("https://files.test/page?sign="+signature)))));
    }
    static ExecuteFileParseMultimodalAiCommand source() {
        var context=new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(10L,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,88L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
        var artifact=new FileParseArtifact(99L,7L,10L,100L,1L,2L,FileParseArtifactRole.PREPROCESS_PAGE,"page","image/png",10L,"a".repeat(64),
                0,"page",100,100,true,false,Map.of(),"SYSTEM",null,"test",Instant.EPOCH);
        return new ExecuteFileParseMultimodalAiCommand(context,7L,10L,100L,200L,"use-case",Map.of(),List.of(artifact),new JsonMapper().readTree("{\"type\":\"object\"}"),"same");
    }
}
