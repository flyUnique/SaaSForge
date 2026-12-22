package io.saasforge.esign.autoconfigure;

import io.saasforge.esign.adapter.provider.esignbao.DefaultEsignbaoHttpClient;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoHttpClient;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProperties;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProviderPort;
import io.saasforge.esign.adapter.provider.noop.NoopEsignDocumentProviderPort;
import io.saasforge.esign.adapter.provider.noop.NoopEsignProviderPort;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.AnnotatedTypeMetadata;

@AutoConfiguration
@EnableConfigurationProperties(EsignbaoProperties.class)
@Import({
        EsignProviderAutoConfiguration.MissingDocumentProviderConfiguration.class,
        EsignProviderAutoConfiguration.MissingSigningProviderConfiguration.class
})
public class EsignProviderAutoConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "esignbao")
    @Conditional(EsignProviderAutoConfiguration.EsignbaoConfiguredCondition.class)
    @ConditionalOnMissingBean(EsignbaoHttpClient.class)
    EsignbaoHttpClient esignbaoHttpClient(EsignbaoProperties properties) {
        return new DefaultEsignbaoHttpClient(properties);
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "esignbao")
    @Conditional(EsignProviderAutoConfiguration.EsignbaoConfiguredCondition.class)
    @ConditionalOnMissingBean({EsignProviderPort.class, EsignDocumentProviderPort.class})
    EsignbaoProviderPort esignbaoProviderPort(EsignbaoHttpClient httpClient, EsignbaoProperties properties) {
        return new EsignbaoProviderPort(httpClient, properties);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "esignbao")
    @Conditional(EsignProviderAutoConfiguration.EsignbaoConfiguredCondition.class)
    static class MissingDocumentProviderConfiguration {

        @Bean
        @ConditionalOnBean(EsignProviderPort.class)
        @ConditionalOnMissingBean(EsignDocumentProviderPort.class)
        EsignDocumentProviderPort esignbaoDocumentProviderPort(
                EsignbaoHttpClient httpClient,
                EsignbaoProperties properties
        ) {
            return new DocumentOnlyProvider(new EsignbaoProviderPort(httpClient, properties));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "esignbao")
    @Conditional(EsignProviderAutoConfiguration.EsignbaoConfiguredCondition.class)
    static class MissingSigningProviderConfiguration {

        @Bean
        @ConditionalOnBean(EsignDocumentProviderPort.class)
        @ConditionalOnMissingBean(EsignProviderPort.class)
        EsignProviderPort esignbaoSigningProviderPort(EsignbaoHttpClient httpClient, EsignbaoProperties properties) {
            return new SigningOnlyProvider(new EsignbaoProviderPort(httpClient, properties));
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "noop")
    @ConditionalOnMissingBean(EsignProviderPort.class)
    EsignProviderPort noopEsignProviderPort() {
        return new NoopEsignProviderPort();
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "noop")
    @ConditionalOnMissingBean(EsignDocumentProviderPort.class)
    EsignDocumentProviderPort noopEsignDocumentProviderPort() {
        return new NoopEsignDocumentProviderPort();
    }

    static final class EsignbaoConfiguredCondition implements Condition {

        private static final String PREFIX = "saasforge.esign.esignbao.";

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !"managed".equalsIgnoreCase(context.getEnvironment().getProperty(PREFIX + "credential-mode"))
                    && hasText(context, "base-url")
                    && hasText(context, "app-id")
                    && hasText(context, "app-secret");
        }

        private boolean hasText(ConditionContext context, String property) {
            String value = context.getEnvironment().getProperty(PREFIX + property);
            return value != null && !value.isBlank();
        }
    }

    private record DocumentOnlyProvider(EsignDocumentProviderPort delegate) implements EsignDocumentProviderPort {

        @Override
        public ProviderDocumentReference upload(ProviderDocumentUpload request) {
            return delegate.upload(request);
        }

        @Override
        public ProviderDocumentState queryStatus(
                Long tenantId,
                ProviderDocumentReference reference,
                boolean requirePdfReady
        ) {
            return delegate.queryStatus(tenantId, reference, requirePdfReady);
        }

        @Override
        public DownloadedProviderDocument download(
                Long tenantId,
                ProviderDocumentReference reference,
                java.net.URI downloadUri
        ) {
            return delegate.download(tenantId, reference, downloadUri);
        }

        @Override
        public java.util.List<ProviderKeywordPosition> resolveKeywordPositions(
                Long tenantId,
                ProviderDocumentReference reference,
                java.util.List<io.saasforge.esign.application.command.EsignKeywordQuery> keywords
        ) {
            return delegate.resolveKeywordPositions(tenantId, reference, keywords);
        }
    }

    private record SigningOnlyProvider(EsignProviderPort delegate) implements EsignProviderPort {

        @Override
        public EsignProvider provider() {
            return delegate.provider();
        }

        @Override
        public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
            return delegate.createFlow(command);
        }

        @Override
        public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
            return delegate.prepareSigner(providerFlowId, signer);
        }

        @Override
        public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
            return delegate.verifyAndParseCallback(request);
        }

        @Override
        public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
            return delegate.downloadSignedFile(tenantId, providerFlowId);
        }

        @Override
        public void cancelFlow(long tenantId, String providerFlowId) {
            delegate.cancelFlow(tenantId, providerFlowId);
        }
    }
}
