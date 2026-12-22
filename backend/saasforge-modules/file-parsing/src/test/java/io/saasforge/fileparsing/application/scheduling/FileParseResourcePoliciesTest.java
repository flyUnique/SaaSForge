package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.fileparsing.config.FileParsingProperties;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseResourcePoliciesTest {
    private final FileParsingProperties properties=new FileParsingProperties();
    private final FileParseResourcePolicy appPolicy=new FileParseResourcePolicy(false,Set.of(),"registered-credential-pool",4,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30),3);
    @Test void exactAppAndProfileRegistrationsDoNotLeakAcrossAppsOrVersions() {
        var registrations=List.of(new FileParseResourceRegistration("ocr","local","text.v1",21L,appPolicy));
        assertThat(FileParseResourcePolicies.resolve(21L,"ocr","local","text.v1",registrations,properties)).isSameAs(appPolicy);
        assertThat(FileParseResourcePolicies.resolve(22L,"ocr","local","text.v1",registrations,properties).resourceKey()).isEqualTo("ocr:local:text.v1:local");
        assertThat(FileParseResourcePolicies.resolve(21L,"ocr","local","text.v2",registrations,properties).resourceKey()).isEqualTo("ocr:local:text.v2:local");
    }
    @Test void aGlobalPoolRequiresExplicitAppAuthorizationBeforeAnyDispatch() {
        var shared=new FileParseResourcePolicy(true,Set.of(21L),"shared-credential-pool",4,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30),4);
        var registrations=List.of(new FileParseResourceRegistration("ocr","local","text.v1",null,shared));
        assertThat(FileParseResourcePolicies.resolve(21L,"ocr","local","text.v1",registrations,properties)).isSameAs(shared);
        assertThatThrownBy(()->FileParseResourcePolicies.resolve(22L,"ocr","local","text.v1",registrations,properties)).isInstanceOf(SecurityException.class).hasMessage("FILE_PARSE_GLOBAL_RESOURCE_DENIED");
    }
    @Test void ambiguousOrMissingTrustedAppCannotSelectAPolicy() {
        var registration=new FileParseResourceRegistration("ocr","local","text.v1",21L,appPolicy);
        assertThatThrownBy(()->FileParseResourcePolicies.resolve(21L,"ocr","local","text.v1",List.of(registration,registration),properties)).hasMessage("FILE_PARSE_RESOURCE_ROUTE_AMBIGUOUS");
        assertThatThrownBy(()->FileParseResourcePolicies.resolve(null,"ocr","local","text.v1",List.of(),properties)).isInstanceOf(IllegalArgumentException.class);
    }
}
