package io.saasforge.app.im;

import io.saasforge.app.im.security.ImReferenceAuthorization;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImScope;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ImReferenceAuthorizationTest {
    @Test void currentCitationDenialHidesOnlyCitationWhileTransientFailureAndIngressStillFail() {
        var failure=new java.util.concurrent.atomic.AtomicReference<RuntimeException>(new ImException("IM_CITATION_UNAVAILABLE"));
        var references=new ImReferenceAuthorization(mock(FileApplicationService.class),Set.of(),(c,s,id,r)->{},(c,s,id,m,b)->{},
                (c,s,id,r)->{throw failure.get();});
        var context=ImIdentityAdapterTest.context(11L,22L,33L,44L);var scope=new ImScope(11L,22L);
        var content=new ImContent(List.of(ImContent.text("Authorized history").parts().getFirst(),
                new ImContent.Part(ImMessageKind.CITATION,null,null,null,null,null,99L,null)));
        assertThat(references.forRead(context,scope,55L,content)).isEqualTo(ImContent.text("Authorized history"));
        assertThatThrownBy(()->references.authorize(context,scope,55L,content)).hasMessage("IM_CITATION_UNAVAILABLE");
        failure.set(new org.springframework.dao.DataAccessResourceFailureException("offline"));
        assertThatThrownBy(()->references.forRead(context,scope,55L,content)).isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    }
    @Test void everyAttachmentReadUsesBusinessBoundFileAuthorizationAndPreservesTransientFailures() {
        var files = mock(FileApplicationService.class);
        var references = new ImReferenceAuthorization(files, Set.of("application/pdf"), (c,s,id,ref) -> { throw new ImException("IM_ACTION_REFERENCE_DENIED"); });
        var context = ImIdentityAdapterTest.context(11L,22L,33L,44L);
        var content = new ImContent(List.of(new ImContent.Part(ImMessageKind.ATTACHMENT,null,"file-code",999L,"biz","record",null,"display.pdf")));
        references.authorize(context,new ImScope(11L,22L),55L,content);
        verify(files).describeContentAccess(org.mockito.ArgumentMatchers.argThat(command -> command.context() == context
                && command.fileCode().equals("file-code") && command.bizType().equals("biz") && command.bizId().equals("record")
                && command.action() == FileAccessAction.PREVIEW));
        doThrow(new FileAccessDeniedException("private reason")).when(files).describeContentAccess(any());
        assertThatThrownBy(() -> references.authorize(context,new ImScope(11L,22L),55L,content))
                .isInstanceOf(ImException.class).hasMessage("IM_FILE_ACCESS_DENIED");
        doThrow(new FileStorageException("temporary",null)).when(files).describeContentAccess(any());
        assertThatThrownBy(() -> references.authorize(context,new ImScope(11L,22L),55L,content)).isInstanceOf(FileStorageException.class);
        assertThatThrownBy(() -> references.authorize(context,new ImScope(11L,22L),55L,
                new ImContent(List.of(new ImContent.Part(ImMessageKind.CITATION,null,null,null,null,null,99L,null)))))
                .isInstanceOf(ImException.class).hasMessage("IM_CITATION_UNAVAILABLE");
    }

    @Test void providerAttachmentRequiresTheExactConversationAndImmutableFile() {
        var files = mock(FileApplicationService.class);
        var references = new ImReferenceAuthorization(files, Set.of("application/pdf"), (c,s,id,ref) -> { });
        var context = ImIdentityAdapterTest.context(11L,22L,33L,44L);
        var scope = new ImScope(11L,22L);
        var attachment = new ImContent(List.of(new ImContent.Part(ImMessageKind.ATTACHMENT, null, "file-code",
                999L, ImProviderAttachments.BIZ_TYPE, "55", null, "display.pdf")));
        when(files.describeContentAccess(any())).thenReturn(
                new FileAccessMetadata("file-code", 999L, "display.pdf", "application/pdf", 5L));
        references.authorize(context, scope, 55L, attachment);
        assertThatThrownBy(() -> references.authorize(context, scope, 56L, attachment))
                .isInstanceOf(ImException.class).hasMessage("IM_FILE_ACCESS_DENIED");
        when(files.describeContentAccess(any())).thenReturn(
                new FileAccessMetadata("file-code", 998L, "display.pdf", "application/pdf", 5L));
        assertThatThrownBy(() -> references.authorize(context, scope, 55L, attachment))
                .isInstanceOf(ImException.class).hasMessage("IM_FILE_ACCESS_DENIED");
    }
}
