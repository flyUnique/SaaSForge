package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowArtifactAuthority;
import io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.PreprocessNativeInspection;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.time.Clock;
import java.util.function.Supplier;

/** Native mechanisms are installed by default; Stage Host publication remains separately guarded. */
@AutoConfiguration(after={FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingPreprocessPersistenceAutoConfiguration.class,
        FileParsingResourceAutoConfiguration.class,FileParsingRuntimeAutoConfiguration.class})
@ConditionalOnBean({FileParseFlowPersistenceSupport.class,FileParsePreprocessUnitRepository.class,FileParseArtifactPort.class,
        FileParseArtifactRepository.class,FileParseStageWorkspaceWriter.class,FileParseResourceAdmission.class})
public class FileParsingToolFlowPreprocessAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseFlowArtifactAuthorityPort.class)
    FileParseFlowArtifactAuthorityPort fileParseFlowArtifactAuthority(FileParseFlowPersistenceSupport support) {
        return new MybatisFileParseFlowArtifactAuthority(support);
    }
    @Bean @ConditionalOnMissingBean(FileParseFlowPreprocessRepository.class)
    FileParseFlowPreprocessRepository fileParseFlowPreprocessRepository(DataSource source,PlatformTransactionManager transactions,ObjectMapper json,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> ids,Clock clock,FileParseFlowArtifactAuthorityPort authority,FileParsePreprocessUnitRepository nativeUnits) {
        return new MybatisFileParseFlowPreprocessRepository(new JdbcTemplate(source),new TransactionTemplate(transactions),json,ids,clock,authority,nativeUnits);
    }
    @Bean @ConditionalOnMissingBean
    ProductionFlowArtifactAdapter productionFlowArtifactAdapter(FileParseFlowArtifactAuthorityPort authority,FileParseFlowPreprocessRepository nativeResults,
            FileParseArtifactRepository artifacts,FileParseArtifactPort files,FileParseStageWorkspaceWriter workspace) {
        return new ProductionFlowArtifactAdapter(authority,nativeResults,artifacts,files,workspace);
    }
    @Bean @ConditionalOnMissingBean
    PreprocessNativeInspection preprocessNativeInspection(FileParseFlowPreprocessRepository nativeResults,FileParseResourceAdmission resources) {
        return new PreprocessNativeInspection(nativeResults,resources);
    }
}
