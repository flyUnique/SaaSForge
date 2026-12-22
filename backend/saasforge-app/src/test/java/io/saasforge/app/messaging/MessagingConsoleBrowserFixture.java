package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

/** Owned PostgreSQL/application for real console verification. No shared database or real secrets. */
public final class MessagingConsoleBrowserFixture {
    private MessagingConsoleBrowserFixture() { }
    public static void main(String[] args) throws Exception {
        var database=new PostgreSQLContainer("postgres:18-alpine");database.start();
        var password="Synthetic-"+UUID.randomUUID();
        var application=new SpringApplicationBuilder(SaaSForgeApplication.class).run(
                "--server.address=127.0.0.1","--server.port=0","--spring.main.keep-alive=false",
                "--spring.datasource.url="+database.getJdbcUrl(),"--spring.datasource.username="+database.getUsername(),"--spring.datasource.password="+database.getPassword(),
                "--saasforge.redis.enabled=false","--saasforge.messaging.enabled=true","--saasforge.messaging.consumer.enabled=false","--saasforge.messaging.outbox.enabled=false",
                "--saasforge.bootstrap.admin.enabled=true","--saasforge.bootstrap.admin.username=admin","--saasforge.bootstrap.admin.password="+password,
                "--saasforge.bootstrap.admin.execution-id=messaging-console-browser","--saasforge.ai.enabled=false","--saasforge.ocr.enabled=false","--saasforge.scheduled-task.bootstrap-enabled=false");
        application.getBean(JdbcTemplate.class).update("update sys_app_client set allowed_origins=cast(? as jsonb) where client_code='platform-admin-web'","[\"http://127.0.0.1:18961\"]");
        var json=new JsonMapper();var port=((WebServerApplicationContext)application).getWebServer().getPort();
        var file=Path.of(System.getProperty("mq.fixture.output"));Files.deleteIfExists(file);Files.createFile(file,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(file,json.writeValueAsString(Map.of("port",port,"password",password,"pid",ProcessHandle.current().pid())));
        Runtime.getRuntime().addShutdownHook(new Thread(()->{application.close();database.close();}));
        System.out.println("MESSAGING_CONSOLE_FIXTURE_READY port="+port);
        new CountDownLatch(1).await();
    }
}
