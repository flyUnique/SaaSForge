package io.saasforge.document.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateMapper;
import io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateMappingMapper;
import io.saasforge.document.application.CompositeDocumentTemplateMappingResolver;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(DocumentPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, DocumentPersistenceAutoConfigurationTest::sqlSessionFactory)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test void nativeRuntimeRepositoryUsesTheRegisteredSharedCacheGateway() {
        var policyChecks = new java.util.concurrent.atomic.AtomicInteger();
        contextRunner
                .withConfiguration(AutoConfigurations.of(io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class, DocumentContentCacheAutoConfiguration.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateRevisionMapper.class, () -> org.mockito.Mockito.mock(io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateRevisionMapper.class))
                .withBean(io.saasforge.cache.core.CachePolicyResolver.class, () -> (code, scope) -> {
                    policyChecks.incrementAndGet();
                    return new io.saasforge.cache.core.ResolvedCachePolicy(io.saasforge.cache.core.CachePolicy.off(), "test");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(io.saasforge.cache.core.CacheSceneRegistry.class).require("metadata-document-template-content").defaultPolicy().mode())
                            .isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
                    assertThat(context.getBean(io.saasforge.document.port.DocumentTemplateRevisionRepository.class).find(1L, 2L, 3L)).isEmpty();
                    assertThat(policyChecks).hasValue(1);
                });
    }

    @Test
    void scansTheDocumentMappersAndRegistersRepositories() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(DocumentTemplateMapper.class);
            assertThat(context).hasSingleBean(io.saasforge.document.port.DocumentTemplateRevisionRepository.class);
            assertThat(context).hasSingleBean(DocumentTemplateRepository.class);
            assertThat(context).hasSingleBean(DocumentTemplateMappingMapper.class);
            assertThat(context).hasSingleBean(DocumentTemplateMappingRepository.class);
        });
    }

    @Test
    void composesTheDocumentResolverAfterMapperRegistration() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        DocumentPersistenceAutoConfiguration.class,
                        DocumentContentAutoConfiguration.class,
                        DocumentPublicationAutoConfiguration.class,
                        DocumentRuntimeAutoConfiguration.class,
                        DocumentRenderingAutoConfiguration.class
                ))
                .withBean(SqlSessionFactory.class, DocumentPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(DocumentTemplateMappingRepository.class);
                    assertThat(context).hasSingleBean(io.saasforge.document.application.DocumentPublishedContentReader.class);
                    assertThat(context).getBean(DocumentTemplateMappingResolver.class)
                            .isInstanceOf(CompositeDocumentTemplateMappingResolver.class);
                });
    }

    @Test
    void missingIndependentCodecDoesNotRegisterAnUnusablePublishedReader() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DocumentPersistenceAutoConfiguration.class, DocumentPublicationAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, DocumentPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DocumentTemplateRepository.class);
                    assertThat(context).doesNotHaveBean(io.saasforge.document.application.DocumentPublishedContentReader.class);
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource()
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
