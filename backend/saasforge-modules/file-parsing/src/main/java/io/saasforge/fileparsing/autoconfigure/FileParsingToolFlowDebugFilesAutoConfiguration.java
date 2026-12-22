package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Native File upload stays outside owner locks; existing publication rechecks the actual current child authority. */
@AutoConfiguration(after={FileParsingToolFlowDebugAdaptersAutoConfiguration.class,FileParsingToolFlowImplementationAutoConfiguration.class})
@ConditionalOnBean(value={DebugFlowOwnerAdapter.class,DebugFlowSourceAccess.class,FileParseDebugFlowAuthorityPort.class,FileParseDebugRepository.class,
        FileParseDebugStagingRepository.class,FileParseDebugOutputFilePort.class,FileParseFlowNativeCallService.class,FileParseFlowBudgetService.class,
        FileParseResourceCalls.class,DebugNativeRawSources.class,DebugFlowRetainedFileProof.class,PlatformTransactionManager.class,Clock.class},
        name="fileParseFlowRuntimeImplementation")
public class FileParsingToolFlowDebugFilesAutoConfiguration {
    @Bean @ConditionalOnMissingBean(DebugFlowFilePublication.class)
    public DebugFlowFilePublication debugFlowFilePublication(FileParseDebugFlowAuthorityPort authority,FileParseDebugRepository debug,
            FileParseDebugOutputFilePort files,DebugFlowSourceAccess sources,DebugNativeRawSources raw,PlatformTransactionManager transactions,
            Clock clock,DebugFlowRetainedFileProof retained) {
        return new DebugFlowFilePublication(authority,debug,files,sources,raw,new TransactionTemplate(transactions),clock,retained);
    }
    @Bean @ConditionalOnMissingBean(DebugFlowFileWriter.class)
    public DebugFlowFileWriter debugFlowFileWriter(DebugFlowOwnerAdapter owners,FileParseDebugFlowAuthorityPort authority,
            FileParseDebugStagingRepository staging,FileParseDebugOutputFilePort files,FileParseFlowNativeCallService calls,
            DebugFlowFilePublication publication,FileParseFlowBudgetService budgets,FileParseResourceCalls runner,
            @Qualifier("fileParseFlowRuntimeImplementation") ExpressionImplementationManifest implementation) {
        // The manifest hashes actual File/FP/common/AsyncJob artifacts and registered executable dependencies.
        String binding=io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall.bindingDigest(implementation);
        return new DebugFlowFileWriter(owners,authority,staging,files,calls,publication,budgets,
                (deadline,dispatch)->runner.executeAdmitted(deadline,dispatch),binding);
    }
}
