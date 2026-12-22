package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugSourceEvidenceAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseDebugSourceContentAdapter;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.debug.FileParseDebugTargetService;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingRuntimeAutoConfiguration.class,FileParsingExecutionUnitPersistenceAutoConfiguration.class})
@ConditionalOnBean({FileApplicationService.class,FileParseRequestRepository.class,AiInvocationRepository.class})
public class FileParsingDebugSourceAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization fileParseDebugAuthorization(
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.FileParseDebugRequesterResolver> requesters,
            FileParseRequestRepository requests,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry> handlers,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.debug.FileParseDebugTargetService> targets) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization(
                (scope, requester) -> requesters.getObject().resolve(scope, requester), requests, handlers::getObject, targets::getObject);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugTargetService fileParseDebugTargetService(
            io.saasforge.fileparsing.port.FileParseProfileRepository profiles,
            io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator validator) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugTargetService(profiles, validator);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup fileParseDebugInflightCallLookup(AiInvocationRepository invocations) {
        return new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(invocations);
    }
    @Bean @ConditionalOnMissingBean
    FileParseDebugSourceContentPort fileParseDebugSourceContent(FileApplicationService files, AppContextResolver apps) {
        return new FileParseDebugSourceContentAdapter(files,apps);
    }
    @Bean @ConditionalOnMissingBean
    FileParseDebugAiSourceEvidencePort fileParseDebugAiSourceEvidence(AiInvocationRepository invocations, ObjectMapper mapper) {
        return new AiModuleFileParseDebugSourceEvidenceAdapter(invocations,new JsonAiInvocationPayloadCodec(mapper));
    }
    @Bean @ConditionalOnMissingBean
    FileParseDebugSourceService fileParseDebugSourceService(FileParseRequestRepository requests,FileParseInputItemRepository inputs,
            FileParseArtifactRepository artifacts,FileParseGroupRepository groups,FileParseArtifactRelationRepository relations,
            FileParseStageReceiptRepository receipts,FileParseExecutionUnitRepository units,FileParsePreprocessUnitRepository preprocess,
            FileParseDebugSourceContentPort content,FileParseDebugAiSourceEvidencePort aiEvidence,FileParseDebugTargetService targets,
            FileParseDebugAuthorization authorization,FileParseExpectedChildPlanner planner) {
        return new FileParseDebugSourceService(requests,inputs,artifacts,groups,relations,receipts,units,preprocess,content,aiEvidence,targets,authorization,planner);
    }
}
