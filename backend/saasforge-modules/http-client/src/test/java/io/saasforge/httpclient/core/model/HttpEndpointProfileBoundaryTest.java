package io.saasforge.httpclient.core.model;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
class HttpEndpointProfileBoundaryTest {
    private HttpEndpointProfile create(String code,String name,String url,List<String> paths,Set<String> methods,Set<String> headers,HttpAuthType auth,HttpAuthenticationBinding ref) {
        return HttpEndpointProfile.create(3L,1L,2L,code,name,URI.create(url),paths,methods,headers,false,auth,ref,Duration.ofSeconds(10),Instant.EPOCH,7L);
    }
    @Test void publicDnsNamesDoNotLookLikePrivateLiterals() {
        for(String host:List.of("fcm.googleapis.com","fd.example.com","10.partner.example","127.partner.example"))
            assertThatCode(()->create("a","A","https://"+host,List.of("/*"),Set.of("GET"),Set.of(),HttpAuthType.NONE,null)).doesNotThrowAnyException();
    }
    @Test void rejectsMatrixTraversalInBasePath() {
        for(String path:List.of("/allowed/..;v=1/admin","/allowed/%2e%2e%3bv=1/admin"))
            assertThatThrownBy(()->create("a","A","https://example.com"+path,List.of("/*"),Set.of("GET"),Set.of(),HttpAuthType.NONE,null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void missingAndOversizeConfigurationIsAnArgumentError() {
        assertThatThrownBy(()->create("a","A","https://example.com",null,Set.of("GET"),Set.of(),HttpAuthType.NONE,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->create("a","A","https://example.com",List.of("/*"),null,Set.of(),HttpAuthType.NONE,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->create("a","A","https://example.com",List.of("/*"),Set.of("GET"),null,HttpAuthType.NONE,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->create("a","A","https://example.com",List.of("/*"),Set.of("GET"),Set.of(),null,null)).isInstanceOf(IllegalArgumentException.class);
        for(String field:List.of("code","name","url")) assertThatThrownBy(()->create(field.equals("code")?"x".repeat(129):"a",field.equals("name")?"x".repeat(129):"A",field.equals("url")?"https://example.com/"+"x".repeat(512):"https://example.com",List.of("/*"),Set.of("GET"),Set.of(),HttpAuthType.NONE,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->create("a","A","https://example.com",List.of("/*"),Set.of("GET"),Set.of(),HttpAuthType.API_KEY,null)).isInstanceOf(IllegalArgumentException.class);
    }
}
