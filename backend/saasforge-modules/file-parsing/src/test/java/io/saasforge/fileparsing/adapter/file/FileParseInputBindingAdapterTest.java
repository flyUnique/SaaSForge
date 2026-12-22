package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.AttachExistingForProcessingCommand;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.InternalProcessingBindingService;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.port.AttachFileParseInputBindingCommand;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseInputBindingAdapterTest {

    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final AppContext APP = new AppContext(2L, "platform", "Platform Console", 1L);

    private final FileApplicationService fileApplicationService = mock(FileApplicationService.class);
    private final InternalProcessingBindingService processingBindingService =
            mock(InternalProcessingBindingService.class);

    @Test
    void describesSourceInputThroughExpectedBusinessBinding() {
        when(fileApplicationService.describeInternalFile(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new InternalFileDescriptor(
                        "F001",
                        "invoice.png",
                        "image/png",
                        1024L,
                        DIGEST
                ));
        FileParseInputBindingAdapter adapter = adapter();

        FileParseSourceInputDescriptor descriptor = adapter.describeSourceInput(
                new DescribeFileParseSourceInputCommand(
                        7L, APP.appId(),
                        "F001",
                        new FileParseSourceBinding("ORDER", "9001", "PRIMARY_DOC")
                )
        );

        assertThat(descriptor).isEqualTo(new FileParseSourceInputDescriptor(
                "F001",
                "invoice.png",
                "image/png",
                1024L,
                DIGEST
        ));
        ArgumentCaptor<DescribeInternalFileCommand> commandCaptor =
                ArgumentCaptor.forClass(DescribeInternalFileCommand.class);
        verify(fileApplicationService).describeInternalFile(commandCaptor.capture());
        DescribeInternalFileCommand command = commandCaptor.getValue();
        assertThat(command.tenantId()).isEqualTo(7L);
        assertThat(command.reference()).isEqualTo(InternalFileReference.fileCode("F001"));
        assertThat(command.expectedBinding())
                .isEqualTo(new ExpectedFileBinding("ORDER", "9001", "PRIMARY_DOC"));
    }

    @Test
    void attachesProcessingInputThroughSourceBusinessBinding() {
        FileParseInputBindingAdapter adapter = adapter();

        adapter.attachProcessingInput(new AttachFileParseInputBindingCommand(
                7L,
                2L,
                301L,
                "F001",
                new FileParseSourceBinding("ORDER", "9001", "PRIMARY_DOC")
        ));

        ArgumentCaptor<AttachExistingForProcessingCommand> commandCaptor =
                ArgumentCaptor.forClass(AttachExistingForProcessingCommand.class);
        verify(processingBindingService).attach(commandCaptor.capture());
        AttachExistingForProcessingCommand command = commandCaptor.getValue();
        assertThat(command.tenantId()).isEqualTo(7L);
        assertThat(command.fileCode()).isEqualTo("F001");
        assertThat(command.sourceBinding())
                .isEqualTo(new ExpectedFileBinding("ORDER", "9001", "PRIMARY_DOC"));
        assertThat(command.processingBinding())
                .isEqualTo(new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "INPUT"));
        assertThat(command.purpose()).isEqualTo("file-parse-input");
        assertThat(command.appContext()).isEqualTo(APP);
        assertThat(command.executionReference()).isEqualTo("FILE_PARSE_REQUEST:301:attach-input");
    }

    private FileParseInputBindingAdapter adapter() {
        return new FileParseInputBindingAdapter(fileApplicationService, processingBindingService, appId -> {
            assertThat(appId).isEqualTo(APP.appId());
            return APP;
        });
    }
}
