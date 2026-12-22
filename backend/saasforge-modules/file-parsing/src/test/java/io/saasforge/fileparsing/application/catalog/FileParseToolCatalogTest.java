package io.saasforge.fileparsing.application.catalog;

import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.support.FileParseToolFlowFixtures;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseToolCatalogTest {
    @Test void listsOnlyRegisteredStageCapabilitiesInStableBoundedPagesWithoutExecutingThem() {
        var handlers = mock(FileParseBusinessHandlerRegistry.class);
        var processors = mock(FileParseProcessorRegistry.class);
        var policies = mock(FileParseExecutionPolicyRegistry.class);
        var adapters = mock(FileParseInputAdapterRegistry.class);
        var service = new FileParseCapabilityCatalogQueryService(handlers, processors, policies, adapters);
        var registrations = new ArrayList<FileParseTool>();
        for (int i = 104; i >= 0; i--) {
            String code = "test.tool" + String.format(java.util.Locale.ROOT, "%03d", i);
            var descriptor = FileParseToolFlowFixtures.tool(code, "1").descriptor();
            registrations.add(new FileParseTool() {
                public FileParseToolDescriptor descriptor() {return descriptor;}
                public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult execute(
                        io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,
                        io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext context) {
                    throw new AssertionError("catalog cannot execute tools");
                }
            });
        }
        var registry = new FileParseToolRegistry(registrations);
        var first = service.tools(registry, FileParseStageCode.EXTRACT, null, new FlowPageQuery(1, 100));
        var last = service.tools(registry, FileParseStageCode.EXTRACT, null, new FlowPageQuery(2, 100));
        assertThat(first.total()).isEqualTo(105);
        assertThat(first.items()).hasSize(100);
        assertThat(first.items().getFirst().descriptor().code()).isEqualTo("test.tool000");
        assertThat(last.items()).hasSize(5);
        assertThat(last.items().getLast().descriptor().code()).isEqualTo("test.tool104");
        assertThat(service.tools(registry, FileParseStageCode.ROUTE, null, new FlowPageQuery(1, 20)).items()).isEmpty();
        assertThat(service.tools(registry, FileParseStageCode.EXTRACT, FileParseToolDescriptor.PortGrant.REMOTE_TOOL, new FlowPageQuery(1, 20)).items()).isEmpty();
        assertThat(first.items()).allSatisfy(value -> assertThat(value.requiresTargetBinding()).isFalse());
        verifyNoInteractions(handlers, processors, policies, adapters);
    }
}
