package io.saasforge.fileparsing.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.adapter.retention.FileParseAsyncJobRetentionReferences;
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
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseProfileRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseArtifactRelationRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseArtifactRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseCandidateItemRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseCandidateCursorRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseCheckpointRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseGroupRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseInputItemRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseIssueRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseRequestRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseResultRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseReviewRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseStageReceiptRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseSubmissionBatchRepository;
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
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = FileParsingFoundationAutoConfiguration.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        FileParseProfileMapper.class,
        FileParseProfileVersionMapper.class,
        FileParseRequestMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class FileParsingPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({
            FileParseProfileMapper.class,
            FileParseProfileVersionMapper.class,
            FileParseRequestMapper.class,
            FileParseStageReceiptMapper.class,
            FileParseResultMapper.class,
            FileParseReviewMapper.class,
            FileParseInputItemMapper.class,
            FileParseArtifactMapper.class,
            FileParseArtifactRelationMapper.class,
            FileParseGroupMapper.class,
            FileParseGroupItemMapper.class,
            FileParseCandidateItemMapper.class,
            FileParseIssueMapper.class,
            FileParseCheckpointMapper.class,
            FileParseSubmissionBatchMapper.class,
            FileParseSubmissionItemMapper.class
    })
    public static MapperScannerConfigurer fileParsingMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(FileParseProfileMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean
    FileParsingEntityConverter fileParsingEntityConverter(ObjectMapper objectMapper) {
        return new FileParsingEntityConverter(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseProfileRepository fileParseProfileRepository(
            FileParseProfileMapper profileMapper,
            FileParseProfileVersionMapper versionMapper,
            FileParsingEntityConverter converter,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisFileParseProfileRepository(profileMapper, versionMapper, converter, contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseRequestRepository fileParseRequestRepository(
            FileParseRequestMapper requestMapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseRequestRepository(requestMapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseStageReceiptRepository fileParseStageReceiptRepository(
            FileParseStageReceiptMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseStageReceiptRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseResultRepository fileParseResultRepository(
            FileParseResultMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseResultRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseReviewRepository fileParseReviewRepository(
            FileParseReviewMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseReviewRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseInputItemRepository fileParseInputItemRepository(
            FileParseInputItemMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseInputItemRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseArtifactRepository fileParseArtifactRepository(
            FileParseArtifactMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseArtifactRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseArtifactRelationRepository fileParseArtifactRelationRepository(
            FileParseArtifactRelationMapper relationMapper,
            FileParseArtifactMapper artifactMapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseArtifactRelationRepository(relationMapper, artifactMapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseGroupRepository fileParseGroupRepository(
            FileParseGroupMapper groupMapper,
            FileParseGroupItemMapper groupItemMapper,
            FileParseArtifactMapper artifactMapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseGroupRepository(groupMapper, groupItemMapper, artifactMapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseCandidateItemRepository fileParseCandidateItemRepository(
            FileParseCandidateItemMapper mapper,
            FileParsingEntityConverter converter,
            FileParsePayloadJsonCodec payloadJson
    ) {
        return new MybatisFileParseCandidateItemRepository(mapper, converter, payloadJson);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseCandidateCursorRepository fileParseCandidateCursorRepository(
            FileParseCandidateItemMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseCandidateCursorRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseIssueRepository fileParseIssueRepository(
            FileParseIssueMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseIssueRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseCheckpointRepository fileParseCheckpointRepository(
            FileParseCheckpointMapper mapper,
            FileParsingEntityConverter converter
    ) {
        return new MybatisFileParseCheckpointRepository(mapper, converter);
    }

    @Bean
    @ConditionalOnMissingBean
    FileParseSubmissionBatchRepository fileParseSubmissionBatchRepository(
            FileParseSubmissionBatchMapper batchMapper,
            FileParseSubmissionItemMapper itemMapper
    ) {
        return new MybatisFileParseSubmissionBatchRepository(batchMapper, itemMapper);
    }
    @Bean
    @ConditionalOnMissingBean(FileParseAsyncJobRetentionReferences.class)
    FileParseAsyncJobRetentionReferences fileParseAsyncJobRetentionReferences(FileParseSubmissionItemMapper mapper) {
        return new FileParseAsyncJobRetentionReferences(mapper);
    }

}
