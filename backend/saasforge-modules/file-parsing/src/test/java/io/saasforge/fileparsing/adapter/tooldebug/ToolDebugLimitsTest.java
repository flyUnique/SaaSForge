package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool;
import io.saasforge.fileparsing.config.FileParsingProperties;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ToolDebugLimitsTest {
    private static final tools.jackson.databind.ObjectMapper JSON=JsonContractSupport.strictMapper();
    private static BuiltinToolDebugOperations.Dependencies tight(FileParsingProperties settings) {
        var p=ToolDebugAlgorithmsTest.ports();
        return new BuiltinToolDebugOperations.Dependencies(p.preprocess(),p.transforms(),p.resources(),p.cpu(),p.calls(),p.ocrTargets(),p.ocrProfiles(),p.ocrFacts(),p.ocr(),p.aiTargets(),p.useCases(),p.requests(),p.aiFacts(),p.ai(),p.compiler(),p.evaluator(),p.expressionProviders(),p.ocrIdentityLookup(),p.aiIdentityLookup(),p.json(),new BuiltinToolDebugOperations.ExecutionPolicy(settings,null,null));
    }
    private static FileParsingProperties settings() {
        var p=new FileParsingProperties();p.setMaxInputBytes(1048576);p.setMaxPages(10);p.setMaxPixelsPerPage(1000000);p.setRequestTimeout(Duration.ofSeconds(5));p.getPreprocess().setLocalPdfRenderDpi(72);p.getPreprocess().setLocalPdfRenderTimeout(Duration.ofSeconds(2));return p;
    }
    @Test void capabilityAndFrozenParametersRespectOneMebibyteTenPagesAndOneSecond() {
        var ports=tight(settings());var operation=BuiltinToolDebugOperations.create(ToolDebugAlgorithmsTest.catalog(),ports).stream().filter(v->v.descriptor().code().equals("pdf.render")).findFirst().orElseThrow();
        assertThat(operation.capability().maximumInputBytes()).isEqualTo(1048576);
        var parameters=JSON.readTree("{\"maxPages\":20,\"dpi\":300,\"maxPixels\":2000000,\"maxOutputBytes\":2097152,\"timeoutSeconds\":1}");
        var frozen=operation.freeze(ToolDebugNativeOperationsTest.user(),JSON.readTree("{\"pageIndex\":0}"),parameters,JSON.createObjectNode());var limits=frozen.path("_frozenLimits");
        assertThat(limits.path("effectiveParameters").path("maxPages").intValue()).isEqualTo(10);
        assertThat(limits.path("effectiveParameters").path("dpi").intValue()).isEqualTo(72);
        assertThat(limits.path("effectiveParameters").path("maxOutputBytes").longValue()).isEqualTo(1048576);
        assertThat(limits.path("effectiveParameters").path("maxPixels").longValue()).isEqualTo(1000000);
        assertThat(operation.executionTimeout(frozen)).isEqualTo(Duration.ofSeconds(1));
        assertThat(limits.path("pdfRenderParameters").path("maxPages").intValue()).isEqualTo(10);
    }
    @Test void actualPdfPageLimitAndSourceByteLimitRejectBeforeTheSelectedOperationCanExceedThem() throws Exception {
        var ports=tight(settings());byte[] pdf;
        try(var document=new PDDocument();var out=new ByteArrayOutputStream()){for(int i=0;i<20;i++)document.addPage(new PDPage());document.save(out);pdf=out.toByteArray();}
        var input=JSON.createObjectNode();var parameters=JSON.readTree("{\"maxPages\":20}");
        assertThatThrownBy(()->ToolDebugLocalOperations.execute(ports,new PdfInspectTool(),ToolDebugAlgorithmsTest.context("pdf.inspect",input,pdf,"application/pdf"),input,parameters,JSON.createObjectNode()))
                .hasMessageContaining("PDF page count exceeds policy");
        var oversized=ToolDebugAlgorithmsTest.context("pdf.inspect",input,new byte[2097152],"application/pdf");
        assertThatThrownBy(()->ToolDebugLocalOperations.execute(ports,new PdfInspectTool(),oversized,input,parameters,JSON.createObjectNode())).hasMessage("TOOL_DEBUG_INPUT_LIMIT");
        verify(oversized,never()).readFile(any());
    }
    @Test void aTighterCurrentPolicyCannotSilentlyExpandOrRewriteTheAcceptedLimits() {
        var settings=settings();var ports=tight(settings);var input=JSON.createObjectNode();var parameters=JSON.createObjectNode();
        var frozen=ToolDebugNativeOperations.freeze(ports,"pdf.inspect",ToolDebugNativeOperationsTest.user(),input,parameters,JSON.createObjectNode());
        assertThat(ports.properties()).isSameAs(settings);assertThat(frozen.path("_frozenLimits").path("maximumInputBytes").longValue()).isEqualTo(1048576);
        settings.setMaxInputBytes(524288);
        assertThat(ToolDebugLimits.freeze(ports,"pdf.inspect",input,parameters).path("maximumInputBytes").longValue()).isEqualTo(524288);
        assertThatThrownBy(()->ToolDebugLimits.verify(ports,"pdf.inspect",input,parameters,frozen)).hasMessage("TOOL_DEBUG_LIMITS_CHANGED");
    }
    @Test void directImageAiKeepsItsRequestDeadlineWhilePdfPreparationHasItsOwnShorterBudget() {
        var settings=settings();settings.setRequestTimeout(Duration.ofMinutes(5));settings.getAi().setRequestTimeout(Duration.ofMinutes(3));settings.getPreprocess().setLocalPdfRenderTimeout(Duration.ofSeconds(30));
        var limits=ToolDebugLimits.freeze(tight(settings),"document.ai-extract",JSON.createObjectNode(),JSON.createObjectNode());
        assertThat(limits.path("timeoutMillis").longValue()).isEqualTo(180000);
        assertThat(limits.path("pdfPreparationTimeoutMillis").longValue()).isEqualTo(30000);
    }
    @Test void shortPureToolExecutionLimitsDoNotBecomeTheWholeQueuedRunDeadline() {
        var ports=tight(settings());var registry=BuiltinToolDebugOperations.create(ToolDebugAlgorithmsTest.catalog(),ports);
        for(String code:java.util.List.of("candidate.collect-pages","expression.eval","document.inspect-page")) {
            var operation=registry.stream().filter(item->item.descriptor().code().equals(code)).findFirst().orElseThrow();
            assertThat(operation.descriptor().resourceLimits().timeoutSeconds()).isEqualTo(1);
            var execution=JSON.createObjectNode();execution.set("_frozenLimits",ToolDebugLimits.freeze(ports,code,JSON.createObjectNode(),JSON.createObjectNode()));
            org.assertj.core.api.Assertions.assertThatCode(()->operation.executionTimeout(execution)).doesNotThrowAnyException();
            assertThat(operation.executionTimeout(execution)).isEqualTo(Duration.ofSeconds(5));
        }
    }
    @Test void actualRegisteredPureToolIsCancelledAtItsOwnOneSecondLimit() {
        var policy=settings();policy.setRequestTimeout(Duration.ofSeconds(5));var resources=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        try(var calls=new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(resources,org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class),policy,java.time.Clock.systemUTC(),java.util.List.of())) {
            var original=ToolDebugAlgorithmsTest.ports();var deps=new BuiltinToolDebugOperations.Dependencies(original.preprocess(),original.transforms(),resources,null,calls,
                    null,null,null,null,null,null,null,null,null,null,null,null,null,null,JSON,new BuiltinToolDebugOperations.ExecutionPolicy(policy,null,null,java.time.Clock.systemUTC()));
            var input=JSON.readTree("{\"candidates\":[{\"value\":1}]}");var context=ToolDebugAlgorithmsTest.context("candidate.collect-pages",input,null,null);var now=java.time.Instant.now();
            whenRunForTimeout(context,now);
            var tool=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool());
            assertThat(tool.descriptor().resourceLimits().timeoutSeconds()).isEqualTo(1);
            org.mockito.Mockito.doAnswer(call->{Thread.sleep(3000);return call.callRealMethod();}).when(tool).execute(any(),any());
            assertThatThrownBy(()->ToolDebugLocalOperations.execute(deps,tool,context,input,JSON.createObjectNode(),JSON.createObjectNode()))
                    .hasMessage("FILE_PARSE_RESOURCE_CALL_TIMEOUT");
        }
    }
    private static void whenRunForTimeout(io.saasforge.fileparsing.port.tooldebug.ToolDebugContext context,java.time.Instant now) {
        var previous=context.run();org.mockito.Mockito.when(context.run()).thenReturn(new io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run(previous.id(),previous.scope(),previous.sessionId(),previous.toolCode(),previous.toolVersion(),previous.implementationDigest(),previous.idempotencyKey(),previous.command(),previous.commandDigest(),previous.asyncJobId(),previous.state(),now,now.plusSeconds(5),now,null,null,null,1,0,null,null,null));
    }
}
