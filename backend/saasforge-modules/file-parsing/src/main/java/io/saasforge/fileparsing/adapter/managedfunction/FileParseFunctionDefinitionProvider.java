package io.saasforge.fileparsing.adapter.managedfunction;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class FileParseFunctionDefinitionProvider implements FunctionDefinitionProvider {

    public static final String DOCUMENT_PREPROCESS_FUNCTION_CODE = "file-parse.document-preprocess-v1";
    public static final String DOCUMENT_EXTRACT_FUNCTION_CODE = "file-parse.document-extract-v1";

    private static final int MAX_ENVELOPE_BYTES = 256 * 1024;

    private final FileParseStageEnvelopeCodec codec;

    public FileParseFunctionDefinitionProvider(FileParseStageEnvelopeCodec codec) {
        this.codec = codec;
    }

    @Override
    public List<FunctionDefinition> definitions() {
        return List.of(
                definition(DOCUMENT_PREPROCESS_FUNCTION_CODE, FileParseStageCode.PREPROCESS),
                definition(DOCUMENT_EXTRACT_FUNCTION_CODE, FileParseStageCode.EXTRACT)
        );
    }

    private FunctionDefinition definition(String functionCode, FileParseStageCode stageCode) {
        return new FunctionDefinition(
                functionCode,
                Set.of(InvocationMode.SYNC, InvocationMode.ASYNC),
                Set.of(
                        ManagedFunctionTransport.DIRECT_HTTP,
                        ManagedFunctionTransport.ALIYUN_FC,
                        ManagedFunctionTransport.TENCENT_SCF,
                        ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH
                ),
                Duration.ofMinutes(5),
                MAX_ENVELOPE_BYTES,
                MAX_ENVELOPE_BYTES,
                input -> validInvocation(input, stageCode),
                output -> validCompletion(output, stageCode)
        );
    }

    private boolean validInvocation(Map<String, Object> input, FileParseStageCode stageCode) {
        return codec.isValidInvocationFor(input, stageCode);
    }

    private boolean validCompletion(Map<String, Object> output, FileParseStageCode stageCode) {
        return codec.isValidCompletionFor(output, stageCode);
    }
}
