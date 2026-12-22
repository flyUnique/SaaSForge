package io.saasforge.app.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.HttpMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LogbackConfigurationResourceTest {

    private static final XPath XPATH = XPathFactory.newInstance().newXPath();

    @Test
    void logbackConfigurationDefinesConsoleAndRollingFileOutput() throws Exception {
        Document document = loadLogbackConfiguration();

        assertThat(text(document, "string(/configuration/appender[@name='CONSOLE']/@class)"))
                .isEqualTo("ch.qos.logback.core.ConsoleAppender");
        assertThat(text(document, "string(/configuration/appender[@name='ROLLING_FILE']/@class)"))
                .isEqualTo("ch.qos.logback.core.rolling.RollingFileAppender");
        assertThat(text(document, "string(/configuration/springProperty[@name='LOG_FILE']/@source)"))
                .isEqualTo("logging.file.name");
        assertThat(text(document, "string(/configuration/springProperty[@name='LOG_FILE_MAX_SIZE']/@source)"))
                .isEqualTo("logging.logback.rollingpolicy.max-file-size");
        assertThat(text(document, "string(/configuration/appender[@name='ROLLING_FILE']/file)"))
                .isEqualTo("${LOG_FILE}");
        assertThat(text(document, "string(/configuration/appender[@name='ROLLING_FILE']/rollingPolicy/maxFileSize)"))
                .isEqualTo("${LOG_FILE_MAX_SIZE}");
        assertThat(text(document, "string(/configuration/appender[@name='ROLLING_FILE']/rollingPolicy/maxHistory)"))
                .isEqualTo("${LOG_FILE_MAX_HISTORY}");
        assertThat(text(document, "string(/configuration/appender[@name='ROLLING_FILE']/rollingPolicy/totalSizeCap)"))
                .isEqualTo("${LOG_FILE_TOTAL_SIZE_CAP}");
        assertThat(text(document, "count(/configuration/root/appender-ref[@ref='CONSOLE'])"))
                .isEqualTo("1");
        assertThat(text(document, "count(/configuration/root/appender-ref[@ref='ROLLING_FILE'])"))
                .isEqualTo("1");
    }

    @Test
    void apacheHttpWireAndHeaderLoggersArePermanentlyDisabledAndNonAdditive() throws Exception {
        Document document = loadLogbackConfiguration();

        for (String logger : new String[] {
                "org.apache.hc.client5.http",
                "org.apache.hc.core5.http",
                "org.apache.hc.client5.http.wire",
                "org.apache.hc.client5.http.headers",
                "org.apache.hc.core5.http.wire",
                "org.apache.hc.core5.http.headers"
        }) {
            String selector = "/configuration/logger[@name='" + logger + "']";
            assertThat(text(document, "string(" + selector + "/@level)"))
                    .as("%s level", logger)
                    .isEqualTo("OFF");
            assertThat(text(document, "string(" + selector + "/@additivity)"))
                    .as("%s additivity", logger)
                    .isEqualTo("false");
        }
    }

    @Test
    void logbackPatternSeparatesSpanIdFromBusinessLogMessage(@TempDir Path tempDir) throws Exception {
        LoggerContext context = new LoggerContext();
        context.setName("logback-configuration-resource-test");
        MockEnvironment environment = new MockEnvironment()
                .withProperty("logging.file.name", tempDir.resolve("saasforge-app.log").toString());

        try {
            configureLogback(context, environment);
            for (String appenderName : new String[] {"CONSOLE", "ROLLING_FILE"}) {
                String line = renderLogLine(context, appenderName);

                assertThat(line)
                        .as("%s separates spanId from message", appenderName)
                        .contains("traceId=trace-test spanId=span-test httpRequest method=GET");
                assertThat(line)
                        .as("%s does not join spanId and message", appenderName)
                        .doesNotContain("spanId=span-testhttpRequest");
            }
        } finally {
            context.stop();
        }
    }

    @Test
    void applicationRuntimeUsesPatchedApacheHttpComponentsVersions() {
        assertAtLeastVersion(CloseableHttpClient.class.getPackage().getImplementationVersion(), 5, 6, 2);
        assertAtLeastVersion(HttpMessage.class.getPackage().getImplementationVersion(), 5, 4, 3);
    }

    private static void assertAtLeastVersion(String version, int major, int minor, int patch) {
        assertThat(version).isNotBlank();
        String[] components = version.split("\\.");
        assertThat(components).hasSizeGreaterThanOrEqualTo(3);
        assertThat(Integer.parseInt(components[0])).isEqualTo(major);
        int actualMinor = Integer.parseInt(components[1]);
        assertThat(actualMinor).isGreaterThanOrEqualTo(minor);
        if (actualMinor == minor) {
            assertThat(Integer.parseInt(components[2])).isGreaterThanOrEqualTo(patch);
        }
    }

    private static Document loadLogbackConfiguration()
            throws IOException, ParserConfigurationException, SAXException {
        ClassPathResource resource = new ClassPathResource("logback-spring.xml");
        assertThat(resource.exists()).isTrue();
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(resource.getInputStream());
    }

    private static String text(Document document, String expression) throws XPathExpressionException {
        return XPATH.evaluate(expression, document);
    }

    private static void configureLogback(LoggerContext context, MockEnvironment environment) throws Exception {
        Class<?> configuratorClass =
                Class.forName("org.springframework.boot.logging.logback.SpringBootJoranConfigurator");
        Constructor<?> constructor =
                configuratorClass.getDeclaredConstructor(LoggingInitializationContext.class);
        constructor.setAccessible(true);
        JoranConfigurator configurator =
                (JoranConfigurator) constructor.newInstance(new LoggingInitializationContext(environment));
        configurator.setContext(context);
        configurator.doConfigure(new ClassPathResource("logback-spring.xml").getURL());
    }

    @SuppressWarnings("unchecked")
    private static String renderLogLine(LoggerContext context, String appenderName) {
        OutputStreamAppender<ILoggingEvent> appender =
                (OutputStreamAppender<ILoggingEvent>) context.getLogger(Logger.ROOT_LOGGER_NAME)
                        .getAppender(appenderName);
        assertThat(appender).as("%s appender", appenderName).isNotNull();

        LoggingEvent event = new LoggingEvent(
                LogbackConfigurationResourceTest.class.getName(),
                context.getLogger("io.saasforge.app.HttpRequestLog"),
                Level.INFO,
                "httpRequest method=GET path=/actuator/prometheus",
                null,
                null
        );
        event.setMDCPropertyMap(Map.of("traceId", "trace-test", "spanId", "span-test"));

        return new String(appender.getEncoder().encode(event), StandardCharsets.UTF_8);
    }
}
