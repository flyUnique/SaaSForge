package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.request.FileParseSubmissionBatchStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionItemStatus;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubmitBatchBusinessFileParseCommandTest {

    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void rejectsEmptyBatchInputItems() {
        assertThatThrownBy(() -> new SubmitBatchBusinessFileParseCommand(
                context(),
                "app-b.invoice.v1",
                List.of(),
                new FileParseBusinessReference("SECONDARY_APP_ACCOUNTING_BOOK", "4001"),
                "batch-1",
                0
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inputItems must not be empty");
    }

    @Test
    void sortsBatchInputItemsByContiguousOrder() {
        SubmitBatchBusinessFileParseCommand command = new SubmitBatchBusinessFileParseCommand(
                context(),
                "app-b.invoice.v1",
                List.of(input("file-2", 1), input("file-1", 0)),
                new FileParseBusinessReference("SECONDARY_APP_ACCOUNTING_BOOK", "4001"),
                "batch-1",
                0
        );

        assertThat(command.inputItems())
                .extracting(SubmitFileParseInputItemCommand::fileCode)
                .containsExactly("file-1", "file-2");
    }

    @Test
    void copiesBatchResultItems() {
        SubmitBatchFileParseRequestResult result = new SubmitBatchFileParseRequestResult(
                91L,
                FileParseSubmissionBatchStatus.ACCEPTED,
                1,
                1,
                0,
                false,
                List.of(
                new SubmitBatchFileParseRequestResult.SubmittedFileParseRequestItemResult(
                        92L,
                        0,
                        "file-1",
                        "client-1",
                        "client-1",
                        null,
                        null,
                        "item-0",
                        101L,
                        201L,
                        FileParseSubmissionItemStatus.ACCEPTED,
                        null,
                        null,
                        1
                )
        ));

        assertThat(result.items()).singleElement()
                .satisfies(item -> {
                    assertThat(item.fileCode()).isEqualTo("file-1");
                    assertThat(item.requestId()).isEqualTo(101L);
                });
    }

    private static SubmitFileParseInputItemCommand input(String fileCode, int itemOrder) {
        return new SubmitFileParseInputItemCommand(
                fileCode,
                fileCode,
                fileCode + ".pdf",
                "application/pdf",
                1024L,
                DIGEST,
                itemOrder,
                FileParseInputSourceKind.BOUND_FILE
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 0L),
                new AppContext(2L, "app-b", "Secondary App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("file-parse:submit"),
                List.of(),
                "trace-1"
        ).withSessionId(601L);
    }
}
