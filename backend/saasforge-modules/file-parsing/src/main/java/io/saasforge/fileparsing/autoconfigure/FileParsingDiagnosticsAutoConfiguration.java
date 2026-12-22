package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugDiagnosticAccess;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after=FileParsingDebugRunAutoConfiguration.class)
@ConditionalOnBean({FileParseDebugSourceService.class,FileParseDebugOutputService.class,FileParseDebugRepository.class})
public class FileParsingDiagnosticsAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseDebugDiagnosticAccess fileParseDebugDiagnosticAccess(FileParseDebugRepository repository,FileParseDebugOutputService outputs,
            FileParseDebugSourceService sources,FileParseDebugOutputFilePort files,ObjectProvider<DebugFlowRetainedFileProof> flowFiles) {
        return new FileParseDebugDiagnosticAccess(repository,outputs,sources,files,values -> {
            var proof=flowFiles.getIfAvailable();
            if(proof==null)throw new IllegalStateException("DEBUG_FLOW_DIAGNOSTIC_PROOF_UNAVAILABLE");
            proof.originals(values);
        });
    }
    @Bean @ConditionalOnMissingBean
    FileParseDiagnosticQueryService fileParseDiagnosticQueryService(FileParseDebugSourceService sources,FileParseArtifactRepository artifacts,
            FileParseArtifactRelationRepository relations,FileParseExecutionUnitRepository units,FileParsePreprocessUnitRepository preprocess,
            FileParseStageReceiptRepository receipts,FileParseDebugDiagnosticAccess access,ObjectMapper json) {
        return new FileParseDiagnosticQueryService(sources,artifacts,relations,units,preprocess,receipts,access,json);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery fileParseDebugSourceSelectionQuery(
            FileParseDebugSourceService sources,io.saasforge.fileparsing.application.debug.FileParseDebugTargetService targets,
            FileParseExecutionUnitRepository units,FileParseArtifactRepository artifacts,FileParseGroupRepository groups,
            FileParseArtifactRelationRepository relations,FileParseStageReceiptRepository receipts,FileParsePreprocessUnitRepository preprocess,
            io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner,ObjectMapper json) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery(sources,targets,units,artifacts,groups,relations,receipts,preprocess,planner,json);
    }

}
