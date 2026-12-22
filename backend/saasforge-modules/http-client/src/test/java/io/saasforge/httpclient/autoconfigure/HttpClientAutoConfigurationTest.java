package io.saasforge.httpclient.autoconfigure;
import io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile.HttpEndpointProfileMapper;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
class HttpClientAutoConfigurationTest {
    @Test void assemblesIndependentProfileManagementAndInvocationFromPersistence() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(HttpClientPersistenceAutoConfiguration.class,HttpClientRuntimeAutoConfiguration.class))
            .withBean(SqlSessionFactory.class,()->mock(SqlSessionFactory.class))
            .withBean(ObjectMapper.class,ObjectMapper::new)
            .withBean(HttpEndpointProfileMapper.class,()->mock(HttpEndpointProfileMapper.class))
            .run(context->{assertThat(context).hasSingleBean(HttpEndpointProfileRepository.class);assertThat(context).hasSingleBean(HttpEndpointProfileService.class);assertThat(context).hasSingleBean(HttpInvocationService.class);});
    }
    @Test void legacyEnvironmentGrantsCannotProvideAuthentication() {
        String variable="HTTP_CAPABILITY_TEST_PROPERTY_ONLY";
        assertThat(System.getenv(variable)).isNull();
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(HttpClientRuntimeAutoConfiguration.class))
            .withBean(HttpEndpointProfileRepository.class,()->mock(HttpEndpointProfileRepository.class))
            .withPropertyValues(variable+"=property-secret", "saasforge.http-client.credentials.grants[0].app-id=1", "saasforge.http-client.credentials.grants[0].tenant-id=2", "saasforge.http-client.credentials.grants[0].profile-id=3", "saasforge.http-client.credentials.grants[0].origin=https://example.com:443", "saasforge.http-client.credentials.grants[0].auth-type=API_KEY", "saasforge.http-client.credentials.grants[0].secret-ref=ref", "saasforge.http-client.credentials.grants[0].env-variable-name="+variable)
            .run(context->{
                var profile=io.saasforge.httpclient.core.model.HttpEndpointProfile.create(3L,1L,2L,"a","A",java.net.URI.create("https://example.com"),java.util.List.of("/*"),java.util.Set.of("GET"),java.util.Set.of(),false,io.saasforge.httpclient.core.model.HttpAuthType.API_KEY,new io.saasforge.httpclient.core.model.HttpAuthenticationBinding(7L,null,null),java.time.Duration.ofSeconds(10),java.time.Instant.EPOCH,7L);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> context.getBean(io.saasforge.httpclient.port.HttpAuthenticationPort.class).prepare(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),profile,new io.saasforge.httpclient.port.UnsignedHttpRequest(profile.baseUrl(),"GET",java.util.Map.of(),new byte[0]),java.time.Instant.now().plusSeconds(10))).hasMessage("HTTP_CREDENTIAL_UNAVAILABLE");
            });
    }
    @Test void usesCustomRepositoryAndDefaultInvocationWithoutDatasource() {
        var repository=mock(HttpEndpointProfileRepository.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(HttpClientRuntimeAutoConfiguration.class))
            .withBean(HttpEndpointProfileRepository.class,()->repository)
            .run(context->{assertThat(context).hasSingleBean(HttpInvocationService.class);assertThat(context.getBean(HttpEndpointProfileRepository.class)).isSameAs(repository);});
    }
    @Test void assemblesHttpAsyncCallbacksWithoutAnyScheduledTaskBean() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(HttpClientRuntimeAutoConfiguration.class,HttpCallbackAutoConfiguration.class))
            .withBean(HttpEndpointProfileRepository.class,()->mock(HttpEndpointProfileRepository.class))
            .withBean(io.saasforge.asynctask.core.AsyncJobService.class,()->mock(io.saasforge.asynctask.core.AsyncJobService.class))
            .withBean(io.saasforge.asynctask.port.AsyncJobRepository.class,()->mock(io.saasforge.asynctask.port.AsyncJobRepository.class))
            .run(context->{
                assertThat(context).hasSingleBean(io.saasforge.httpclient.core.service.HttpCallbackService.class);
                assertThat(context).hasSingleBean(io.saasforge.httpclient.adapter.asynctask.HttpCallbackAsyncJobHandler.class);
                assertThat(context).hasSingleBean(io.saasforge.httpclient.core.service.HttpCallbackExecutor.class);
                org.assertj.core.api.Assertions.assertThatThrownBy(()->context.getBean(io.saasforge.httpclient.port.HttpCallbackExecutionContextResolver.class)
                        .authorizeSubmission(null)).hasMessage("HTTP_CALLBACK_AUTHORITY_UNAVAILABLE");
            });
    }

}
