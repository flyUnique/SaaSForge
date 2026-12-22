package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDecisionRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDependencyRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Actual Golden source and reuse mechanisms. Concrete invocation factories still require all their own ports. */
@AutoConfiguration(after={FileParsingToolFlowDebugAuthorityAutoConfiguration.class,FileParsingToolFlowDebugProofAutoConfiguration.class,
        FileParsingDebugCaseAutoConfiguration.class,FileParsingToolFlowTargetAutoConfiguration.class})
@ConditionalOnBean({FileParseDebugFlowAuthorityPort.class,FileParseDebugRepository.class,FileParseDebugAuthorization.class,FileParseDebugCaseService.class,
        FileParseDebugSourceService.class,FileParseDebugFilePort.class,FileParseDebugOutputFilePort.class,DebugFlowRetainedFileProof.class,
        FileParseFlowDecisionRepository.class,FileParseFlowDependencyRepository.class,FileParseFlowPlanResolver.class,FileParseFlowTargetBindingPort.class,PlatformTransactionManager.class,Clock.class})
public class FileParsingToolFlowDebugAdaptersAutoConfiguration {
    @Bean @ConditionalOnMissingBean(DebugFlowOwnerAdapter.class)
    public DebugFlowOwnerAdapter debugFlowOwnerAdapter(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository debug,FileParseDebugAuthorization authorization,Clock clock) {
        return new DebugFlowOwnerAdapter(authority,debug,authorization,clock);
    }
    @Bean @ConditionalOnMissingBean(DebugFlowSourceAccess.class)
    public DebugFlowSourceAccess debugFlowSourceAccess(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository debug,FileParseDebugCaseService cases,
            FileParseDebugSourceService sources,FileParseDebugAuthorization authorization,FileParseDebugFilePort references) {
        return new DebugFlowSourceAccess(authority,debug,cases,sources,authorization,references);
    }
    @Bean @ConditionalOnMissingBean(DebugFlowToolSources.class)
    public DebugFlowToolSources debugFlowToolSources(FileParseDebugRepository debug,FileParseDebugOutputFilePort files,DebugFlowRetainedFileProof retained) {
        return new DebugFlowToolSources(debug,files,retained);
    }
    @Bean @ConditionalOnMissingBean(DebugFlowRetainedFileReuse.class)
    public DebugFlowRetainedFileReuse debugFlowRetainedFileReuse(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository debug,
            FileParseDebugOutputFilePort files,DebugFlowSourceAccess access,DebugFlowRetainedFileProof proof,FileParseFlowDecisionRepository decisions,
            FileParseFlowDependencyRepository dependencies,PlatformTransactionManager transactions,Clock clock) {
        return new DebugFlowRetainedFileReuse(authority,debug,files,access,proof,decisions,dependencies,new TransactionTemplate(transactions),clock);
    }
    @Bean @ConditionalOnMissingBean(DebugFlowToolReader.class)
    public DebugFlowToolReader debugFlowToolReader(DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,DebugFlowToolSources sources,
            FileParseDebugOutputFilePort files,DebugFlowRetainedFileReuse reuse) {
        return new DebugFlowToolReader(owners,access,sources,files,reuse);
    }
    @Bean @ConditionalOnMissingBean(DebugFlowInvocationBindings.class)
    public DebugFlowInvocationBindings debugFlowInvocationBindings(DebugFlowOwnerAdapter owners,DebugFlowSourceAccess access,FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets) {
        return new DebugFlowInvocationBindings(owners,access,plans,targets);
    }
}
