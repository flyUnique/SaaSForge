package io.saasforge.fileparsing.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileVersionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactRelationMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseCandidateItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseCheckpointMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseGroupItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseGroupMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseInputItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseIssueMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseRequestMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseResultMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseReviewMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseSubmissionBatchMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseSubmissionItemMapper;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCandidateCursorRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseReviewRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingPersistenceAutoConfigurationTest {

    @Test void nativeRuntimeRepositoryUsesTheRegisteredSharedCacheGateway() {
        var policyChecks = new java.util.concurrent.atomic.AtomicInteger();
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingPersistenceAutoConfiguration.class))

                .withBean(SqlSessionFactory.class, FileParsingPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(FileParsePayloadJsonCodec.class, () -> new FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()))
                .withConfiguration(AutoConfigurations.of(io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class, FileParsingContentCacheAutoConfiguration.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(FileParseProfileMapper.class, () -> mock(FileParseProfileMapper.class))
                .withBean(FileParseProfileVersionMapper.class, () -> mock(FileParseProfileVersionMapper.class))
                .withBean(FileParseRequestMapper.class, () -> mock(FileParseRequestMapper.class))
                .withBean(FileParseStageReceiptMapper.class, () -> mock(FileParseStageReceiptMapper.class))
                .withBean(FileParseResultMapper.class, () -> mock(FileParseResultMapper.class))
                .withBean(FileParseReviewMapper.class, () -> mock(FileParseReviewMapper.class))
                .withBean(FileParseArtifactMapper.class, () -> mock(FileParseArtifactMapper.class))
                .withBean(FileParseArtifactRelationMapper.class, () -> mock(FileParseArtifactRelationMapper.class))
                .withBean(FileParseCandidateItemMapper.class, () -> mock(FileParseCandidateItemMapper.class))
                .withBean(FileParseCheckpointMapper.class, () -> mock(FileParseCheckpointMapper.class))
                .withBean(FileParseGroupItemMapper.class, () -> mock(FileParseGroupItemMapper.class))
                .withBean(FileParseGroupMapper.class, () -> mock(FileParseGroupMapper.class))
                .withBean(FileParseInputItemMapper.class, () -> mock(FileParseInputItemMapper.class))
                .withBean(FileParseIssueMapper.class, () -> mock(FileParseIssueMapper.class))
                .withBean(FileParseSubmissionBatchMapper.class, () -> mock(FileParseSubmissionBatchMapper.class))
                .withBean(FileParseSubmissionItemMapper.class, () -> mock(FileParseSubmissionItemMapper.class))
                .withBean(io.saasforge.cache.core.CachePolicyResolver.class, () -> (code, scope) -> {
                    policyChecks.incrementAndGet();
                    return new io.saasforge.cache.core.ResolvedCachePolicy(io.saasforge.cache.core.CachePolicy.off(), "test");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(io.saasforge.cache.core.CacheSceneRegistry.class).require("metadata-file-parse-profile-content").defaultPolicy().mode())
                            .isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
                    assertThat(context.getBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class).findVersionById(1L, 3L)).isEmpty();
                    assertThat(policyChecks).hasValue(1);
                });
    }

    @Test
    void registersMapperScannerWhenMappersAreNotProvided() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileParsingPersistenceAutoConfiguration.class))

                .withBean(SqlSessionFactory.class, FileParsingPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(FileParsePayloadJsonCodec.class,
                        () -> new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()))
                .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(FileParseStageReceiptRepository.class, () -> mock(FileParseStageReceiptRepository.class))
                .withBean(FileParseResultRepository.class, () -> mock(FileParseResultRepository.class))
                .withBean(FileParseReviewRepository.class, () -> mock(FileParseReviewRepository.class))
                .run(context -> assertThat(context).hasSingleBean(MapperScannerConfigurer.class));
    }

    @Test
    void registersRepositoriesWhenMappersAreProvided() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileParsingPersistenceAutoConfiguration.class))

                .withBean(SqlSessionFactory.class, FileParsingPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(FileParseProfileMapper.class, () -> mock(FileParseProfileMapper.class))
                .withBean(FileParseProfileVersionMapper.class, () -> mock(FileParseProfileVersionMapper.class))
                .withBean(FileParseRequestMapper.class, () -> mock(FileParseRequestMapper.class))
                .withBean(FileParseStageReceiptMapper.class, () -> mock(FileParseStageReceiptMapper.class))
                .withBean(FileParseResultMapper.class, () -> mock(FileParseResultMapper.class))
                .withBean(FileParseReviewMapper.class, () -> mock(FileParseReviewMapper.class))
                .withBean(FileParseInputItemMapper.class, () -> mock(FileParseInputItemMapper.class))
                .withBean(FileParseArtifactMapper.class, () -> mock(FileParseArtifactMapper.class))
                .withBean(FileParseArtifactRelationMapper.class, () -> mock(FileParseArtifactRelationMapper.class))
                .withBean(FileParseGroupMapper.class, () -> mock(FileParseGroupMapper.class))
                .withBean(FileParseGroupItemMapper.class, () -> mock(FileParseGroupItemMapper.class))
                .withBean(FileParseCandidateItemMapper.class, () -> mock(FileParseCandidateItemMapper.class))
                .withBean(FileParseIssueMapper.class, () -> mock(FileParseIssueMapper.class))
                .withBean(FileParseCheckpointMapper.class, () -> mock(FileParseCheckpointMapper.class))
                .withBean(FileParseSubmissionBatchMapper.class, () -> mock(FileParseSubmissionBatchMapper.class))
                .withBean(FileParseSubmissionItemMapper.class, () -> mock(FileParseSubmissionItemMapper.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(FileParsePayloadJsonCodec.class,
                        () -> new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()))
                .run(context -> {
                    assertThat(context).hasSingleBean(FileParseProfileRepository.class);
                    assertThat(context).hasSingleBean(FileParseRequestRepository.class);
                    assertThat(context).hasSingleBean(FileParseStageReceiptRepository.class);
                    assertThat(context).hasSingleBean(FileParseResultRepository.class);
                    assertThat(context).hasSingleBean(FileParseReviewRepository.class);
                    assertThat(context).hasSingleBean(FileParseInputItemRepository.class);
                    assertThat(context).hasSingleBean(FileParseArtifactRepository.class);
                    assertThat(context).hasSingleBean(FileParseArtifactRelationRepository.class);
                    assertThat(context).hasSingleBean(FileParseGroupRepository.class);
                    assertThat(context).hasSingleBean(FileParseCandidateItemRepository.class);
                    assertThat(context).hasSingleBean(FileParseCandidateCursorRepository.class);
                    assertThat(context).hasSingleBean(FileParseIssueRepository.class);
                    assertThat(context).hasSingleBean(FileParseCheckpointRepository.class);
                    assertThat(context).hasSingleBean(FileParseSubmissionBatchRepository.class);
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource("org.postgresql.Driver", "jdbc:postgresql://localhost/not-used", "test", "test")
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
