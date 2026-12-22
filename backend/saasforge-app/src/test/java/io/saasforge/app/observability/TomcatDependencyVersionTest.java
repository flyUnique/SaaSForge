package io.saasforge.app.observability;

import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TomcatDependencyVersionTest {

    @Test
    void usesBoot4Tomcat11Line() {
        String version = Tomcat.class.getPackage().getImplementationVersion();

        assertThat(version).isNotBlank().startsWith("11.0.");
        assertThat(Integer.parseInt(version.substring(version.lastIndexOf('.') + 1)))
                .isGreaterThanOrEqualTo(24);
    }
}
