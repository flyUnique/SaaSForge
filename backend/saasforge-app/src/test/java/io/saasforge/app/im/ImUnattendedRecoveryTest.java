package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

@Testcontainers
class ImUnattendedRecoveryTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static final AtomicLong IDS = new AtomicLong(98000000L);
    static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    static HttpBoundary boundary;
    ApplicationContext beans;
    JdbcTemplate jdbc;

    @Test
    void
            realFixedDelayScannerRecoversRetainedDispatchAndDeliveryAcrossFreshCompleteApplicationContexts()
                    throws Exception {
        try (var external = new HttpBoundary()) {
            boundary = external;
            Long deliveryId;
            Long jobId;
            Long runId;
            Long scheduleId;
            long firstTriggers;
            Long queuedDispatch;
            Long queuedJob;
            var a = start();
            var acceptorA = acceptor(a);
            com.zaxxer.hikari.HikariDataSource poolA =
                    a.getBean(com.zaxxer.hikari.HikariDataSource.class);
            int portA =
                    ((org.springframework.boot.web.server.servlet.context
                                            .ServletWebServerApplicationContext)
                                    a)
                            .getWebServer()
                            .getPort();
            try {
                beans = a;
                jdbc = a.getBean(JdbcTemplate.class);
                assertLocalTransport(a);
                scheduleId = assertActualTimer(a);
                var scope = new ImScope(960101L, 960201L);
                var actor = seedActor(scope, 960301L);
                Long definition = seedRoute(actor);
                var api = a.getBean(io.saasforge.app.im.web.ImApiService.class);
                var channel =
                        api.createChannel(
                                actor,
                                ImCredentialFixture.signed(a, actor, definition));
                var pending =
                        api.proposeBinding(
                                actor,
                                channel.id(),
                                new io.saasforge.app.im.web.ImRequests.ProposeBinding(
                                        "restart-user", "960301"));
                api.activateBinding(actor, pending.id());
                var json = new tools.jackson.databind.json.JsonMapper();
                byte[] raw =
                        json.writeValueAsBytes(
                                new io.saasforge.app.im.web.ImRequests.Webhook(
                                        "restart-message",
                                        "restart-conversation",
                                        "restart-user",
                                        ImContent.text("recover retained delivery")));
                var protocol = a.getBean(io.saasforge.app.im.channel.ImSignedProtocol.class);
                String timestamp = Long.toString(Instant.now().getEpochSecond());
                String signature =
                        protocol.sign(
                                java.util.Base64.getDecoder().decode(KEY),
                                "message",
                                "POST",
                                channel.publicKey(),
                                timestamp,
                                raw);
                try (var client = java.net.http.HttpClient.newHttpClient()) {
                    var response =
                            client.send(
                                    java.net.http.HttpRequest.newBuilder(
                                                    java.net.URI.create(
                                                            "http://127.0.0.1:"
                                                                    + portA
                                                                    + "/api/v1/im/webhooks/"
                                                                    + channel.publicKey()))
                                            .header("Content-Type", "application/json")
                                            .header("X-Im-Timestamp", timestamp)
                                            .header("X-Im-Signature", signature)
                                            .POST(
                                                    java.net.http.HttpRequest.BodyPublishers
                                                            .ofByteArray(raw))
                                            .build(),
                                    java.net.http.HttpResponse.BodyHandlers.ofByteArray());
                    assertThat(response.statusCode())
                            .as(
                                    new String(
                                            response.body(),
                                            java.nio.charset.StandardCharsets.UTF_8))
                            .isEqualTo(200);
                }
                // All progression is from the real Spring timer and generic worker; this test only
                // observes SQL.
                org.awaitility.Awaitility.await()
                        .atMost(Duration.ofSeconds(60))
                        .untilAsserted(
                                () -> {
                                    assertThat(
                                                    jdbc.queryForObject(
                                                            "select count(*) from im_delivery where"
                                                                + " state='RETRYABLE'",
                                                            Integer.class))
                                            .isEqualTo(1);
                                    assertThat(
                                                    jdbc.queryForObject(
                                                            "select count(*) from im_work_job w"
                                                                + " join async_job j on"
                                                                + " j.job_id=w.current_job_id where"
                                                                + " w.work_kind='DELIVERY' and"
                                                                + " j.status='PENDING'",
                                                            Integer.class))
                                            .isEqualTo(1);
                                });
                var retained =
                        jdbc.queryForMap(
                                "select d.id,w.current_job_id from im_delivery d join im_dispatch x"
                                    + " on x.id=d.dispatch_id join im_work_job w on w.work_id=d.id"
                                    + " and w.work_kind='DELIVERY'");
                deliveryId = ((Number) retained.get("id")).longValue();
                jobId = ((Number) retained.get("current_job_id")).longValue();
                runId = jdbc.queryForObject("select run_id from im_dispatch", Long.class);
                assertThat(
                                jdbc.queryForObject(
                                        "select next_attempt_at>now() from im_delivery where id=?",
                                        Boolean.class,
                                        deliveryId))
                        .isTrue();
                assertThat(
                                jdbc.queryForObject(
                                        "select trigger_mode from async_job where job_id=?",
                                        String.class,
                                        jobId))
                        .isEqualTo("SCHEDULED");
                assertThat(external.modelCalls.get()).isEqualTo(1);
                assertThat(external.deliveryBodies).hasSize(1);
                var nativeChannel =
                        api.createChannel(
                                actor,
                                new io.saasforge.app.im.web.ImRequests.CreateChannel(
                                        ImChannelType.NATIVE,
                                        definition.toString(),
                                        "main",
                                        null,
                                        null,
                                        true, null));
                var nativeConversation =
                        api.createConversation(
                                actor,
                                new io.saasforge.app.im.web.ImRequests.CreateConversation(
                                        nativeChannel.id().toString()));
                long lastTick = triggerCount(scheduleId);
                org.awaitility.Awaitility.await()
                        .atMost(Duration.ofSeconds(8))
                        .until(() -> triggerCount(scheduleId) > lastTick);
                // A completed real tick gives a five-second fixed-delay window for supported
                // intake/close.
                var queued =
                        api.send(
                                actor,
                                nativeConversation.id(),
                                new io.saasforge.app.im.web.ImRequests.Send(
                                        "retained-native-input",
                                        ImContent.text("recover retained execution"),
                                        ImVisibility.RECIPIENT,
                                        null));
                queuedDispatch = queued.dispatchId();
                queuedJob =
                        jdbc.queryForObject(
                                "select current_job_id from im_work_job where work_kind='DISPATCH'"
                                    + " and work_id=?",
                                Long.class,
                                queuedDispatch);
                firstTriggers = triggerCount(scheduleId);
            } finally {
                a.close();
            }
            assertThat(a.isActive()).isFalse();
            assertThat(poolA.isClosed()).isTrue();
            assertThat(POSTGRES.isRunning()).isTrue();
            assertPortClosed(portA);
            assertThat(acceptorA.isAlive()).as("A acceptor has exited before B starts").isFalse();
            var retainedJdbc =
                    new JdbcTemplate(
                            new org.springframework.jdbc.datasource.DriverManagerDataSource(
                                    POSTGRES.getJdbcUrl(),
                                    POSTGRES.getUsername(),
                                    POSTGRES.getPassword()));
            assertThat(
                            retainedJdbc.queryForObject(
                                    "select state from im_dispatch where id=?",
                                    String.class,
                                    queuedDispatch))
                    .isEqualTo("QUEUED");
            assertThat(
                            retainedJdbc.queryForObject(
                                    "select status from async_job where job_id=?",
                                    String.class,
                                    queuedJob))
                    .isEqualTo("PENDING");
            external.accept = true;
            var b = start();
            var poolB = b.getBean(com.zaxxer.hikari.HikariDataSource.class);
            var acceptorB = acceptor(b);
            int portB =
                    ((org.springframework.boot.web.server.servlet.context
                                            .ServletWebServerApplicationContext)
                                    b)
                            .getWebServer()
                            .getPort();
            try (b) {
                assertThat(b).isNotSameAs(a);
                assertThat(b.getBean(com.zaxxer.hikari.HikariDataSource.class)).isNotSameAs(poolA);
                beans = b;
                jdbc = b.getBean(JdbcTemplate.class);
                assertLocalTransport(b);
                assertThat(assertActualTimer(b)).isEqualTo(scheduleId);
                final Long retainedDelivery = deliveryId;
                // Delivery commits before the scanner records its completed tick; await both
                // persisted facts.
                org.awaitility.Awaitility.await()
                        .atMost(Duration.ofSeconds(25))
                        .untilAsserted(
                                () -> {
                                    assertThat(
                                                    jdbc.queryForObject(
                                                            "select state from im_delivery where"
                                                                + " id=?",
                                                            String.class,
                                                            retainedDelivery))
                                            .isEqualTo("ACCEPTED");
                                    assertThat(triggerCount(scheduleId))
                                            .isGreaterThan(firstTriggers);
                                });
                assertThat(
                                jdbc.queryForObject(
                                        "select current_job_id from im_work_job where"
                                            + " work_kind='DELIVERY' and work_id=?",
                                        Long.class,
                                        deliveryId))
                        .isEqualTo(jobId);
                org.awaitility.Awaitility.await()
                        .atMost(Duration.ofSeconds(5))
                        .untilAsserted(
                                () ->
                                        assertThat(
                                                        jdbc.queryForObject(
                                                                "select status from async_job where"
                                                                    + " job_id=?",
                                                                String.class,
                                                                jobId))
                                                .isEqualTo("SUCCEEDED"));
                assertThat(
                                jdbc.queryForObject(
                                        "select count(*) from agent_run where id=? and"
                                            + " status='SUCCEEDED'",
                                        Integer.class,
                                        runId))
                        .isEqualTo(1);
                org.awaitility.Awaitility.await()
                        .atMost(Duration.ofSeconds(20))
                        .untilAsserted(
                                () -> {
                                    assertThat(
                                                    jdbc.queryForObject(
                                                            "select count(*) from im_message where"
                                                                + " role='BOT'",
                                                            Integer.class))
                                            .isEqualTo(2);
                                    assertThat(
                                                    jdbc.queryForObject(
                                                            "select count(*) from im_delivery where"
                                                                + " state='ACCEPTED'",
                                                            Integer.class))
                                            .isEqualTo(2);
                                });
                assertThat(jdbc.queryForObject("select count(*) from im_dispatch", Integer.class))
                        .isEqualTo(2);
                assertThat(
                                jdbc.queryForObject(
                                        "select count(*) from agent_run where status='SUCCEEDED'",
                                        Integer.class))
                        .isEqualTo(2);
                assertThat(external.modelCalls.get()).isEqualTo(2);
                assertThat(external.deliveryBodies).hasSize(2);
                assertThat(external.deliveryBodies.get(1))
                        .isEqualTo(external.deliveryBodies.get(0));
                assertThat(external.failure.get()).isNull();
            }
            assertThat(poolB.isClosed()).isTrue();
            assertThat(acceptorB.isAlive())
                    .as("B acceptor has exited before PostgreSQL stops")
                    .isFalse();
            assertPortClosed(portB);
            assertThat(POSTGRES.isRunning()).isTrue();
        } finally {
            boundary = null;
        }
    }

    static Thread acceptor(org.springframework.context.ConfigurableApplicationContext context) {
        var server =
                (org.springframework.boot.tomcat.TomcatWebServer)
                        ((org.springframework.boot.web.server.servlet.context
                                                .ServletWebServerApplicationContext)
                                        context)
                                .getWebServer();
        var protocol =
                (org.apache.coyote.AbstractProtocol<?>)
                        server.getTomcat().getConnector().getProtocolHandler();
        var endpoint =
                (org.apache.tomcat.util.net.AbstractEndpoint<?, ?>)
                        org.springframework.test.util.ReflectionTestUtils.getField(
                                protocol, "endpoint");
        String name = endpoint.getName() + "-Acceptor";
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals(name) && thread.isAlive())
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing live owned acceptor: " + name));
    }

    private static void assertLocalTransport(
            org.springframework.context.ConfigurableApplicationContext context) {
        var transport = context.getBean(io.saasforge.app.im.channel.ImHttpTransport.class);
        assertThat(context.getBeansOfType(io.saasforge.app.im.channel.ImHttpTransport.class))
                .hasSize(1);
        assertThat(transport).isSameAs(context.getBean("localReceiver"));
        assertThat(
                        org.springframework.test.util.ReflectionTestUtils.getField(
                                context.getBean(
                                        io.saasforge.app.im.channel.SignedImDeliveryAdapter.class),
                                "transport"))
                .isSameAs(transport);
    }

    private long triggerCount(Long schedule) {
        return jdbc.queryForObject(
                "select count(*) from scheduled_task_trigger_record where schedule_id=? and"
                    + " scheduler_type='SPRING' and trigger_type='FIXED_DELAY' and"
                    + " status='SUCCEEDED'",
                Long.class,
                schedule);
    }

    private Long assertActualTimer(
            org.springframework.context.ConfigurableApplicationContext context) {
        assertThat(
                        context.getBean(
                                io.saasforge.scheduledtask.adapter.scheduler.spring
                                        .ScheduledTaskBootstrap.class))
                .isNotNull();
        assertThat(
                        context.getBean(
                                io.saasforge.scheduledtask.adapter.scheduler.spring
                                        .SpringScheduledTaskSchedulerAdapter.class))
                .isNotNull();
        assertThat(context.getBean(org.springframework.scheduling.TaskScheduler.class))
                .isInstanceOf(
                        org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler.class);
        assertThat(
                        org.mockito.Mockito.mockingDetails(
                                        context.getBean("asyncJobTrigger", AsyncJobTrigger.class))
                                .isMock())
                .isFalse();
        var row =
                context.getBean(JdbcTemplate.class)
                        .queryForMap(
                                "select"
                                    + " s.id,s.fixed_delay_seconds,s.schedule_type,s.scheduler_type,s.status,d.task_source"
                                    + " from scheduled_task_schedule s join"
                                    + " scheduled_task_definition d on d.id=s.definition_id where"
                                    + " d.task_code='async-job-due-job-scanner'");
        assertThat(row)
                .containsEntry("fixed_delay_seconds", 5)
                .containsEntry("schedule_type", "FIXED_DELAY")
                .containsEntry("scheduler_type", "SPRING")
                .containsEntry("status", "ENABLED")
                .containsEntry("task_source", "CODE_REGISTERED");
        return ((Number) row.get("id")).longValue();
    }

    private static void assertPortClosed(int port) {
        org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(3))
                .until(
                        () -> {
                            try (var socket = new java.net.Socket()) {
                                socket.connect(
                                        new java.net.InetSocketAddress("127.0.0.1", port), 200);
                                return false;
                            } catch (java.io.IOException closed) {
                                return true;
                            }
                        });
    }

    private static org.springframework.context.ConfigurableApplicationContext start() {
        var properties = new java.util.ArrayList<String>(List.of(PROPERTIES));
        properties.add("spring.datasource.url=" + POSTGRES.getJdbcUrl());
        properties.add("spring.datasource.username=" + POSTGRES.getUsername());
        properties.add("spring.datasource.password=" + POSTGRES.getPassword());
        properties.add("saasforge.ai.openai-compatible.base-url=" + boundary.uri(""));
        properties.add("server.address=127.0.0.1");
        properties.add("server.port=0");
        properties.add("spring.main.banner-mode=off");
        properties.add("saasforge.scheduled-task.bootstrap-enabled=true");
        properties.add("saasforge.scheduled-task.async-job-scanner.fixed-delay=5s");
        return new org.springframework.boot.builder.SpringApplicationBuilder(
                        SaaSForgeApplication.class, ExternalBoundaries.class, ImManagedAiFixtureConfiguration.class)
                .web(org.springframework.boot.WebApplicationType.SERVLET)
                .run(properties.stream().map(value -> "--" + value).toArray(String[]::new));
    }

    private static final String[] PROPERTIES = {
        "saasforge.auth.token-secret=im-production-flow-fixture-signing-secret",
        "saasforge.im.approved-origins[0]=https://93.184.216.34:443",










        ImManagedAiFixtureConfiguration.ACTIVE_KEYRING,
        ImManagedAiFixtureConfiguration.KEYRING,
        "saasforge.redis.enabled=false",
        "saasforge.messaging.enabled=false",
        "saasforge.ocr.enabled=false",
        "saasforge.sandbox.enabled=false",
            "saasforge.ai.enabled=true",
        "saasforge.ai.provider=fixture",
        "saasforge.ai.protocol=openai-compatible",
        ImManagedAiFixtureConfiguration.PROVIDER,
        ImManagedAiFixtureConfiguration.AGENT_PROVIDER,
        "saasforge.ai.model-profiles.fixture.model=fixture-model",
        "saasforge.ai.model-profiles.fixture.max-input-tokens=8000",
        "saasforge.ai.model-profiles.fixture.max-output-tokens=2000",
        "saasforge.agent.platform-hard-policy.execution-enabled=true",
    };

    private SecurityContext seedActor(ImScope target, Long user) {
        String appCode = "im-flow-" + target.sourceAppId(),
                tenantCode = "im-flow-" + target.tenantId();
        jdbc.update(
                "insert into"
                    + " sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no)"
                    + " values (?,?,?,'BUSINESS','ACTIVE','{}',now(),now(),0) on conflict do"
                    + " nothing",
                target.sourceAppId(),
                appCode,
                "IM Flow");
        jdbc.update(
                "insert into"
                    + " sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                    + " values (?,?,?,'ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on"
                    + " conflict do nothing",
                target.tenantId(),
                tenantCode,
                "IM Flow");
        jdbc.update(
                "insert into"
                    + " sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no)"
                    + " values (?,?,?,'ACTIVE','{}',now(),now(),now(),0) on conflict do nothing",
                IDS.incrementAndGet(),
                target.tenantId(),
                target.sourceAppId());
        jdbc.update(
                "insert into"
                    + " sys_user(id,user_type,username,password_hash,display_name,status,mfa_enabled,created_at,updated_at,"
                    + "created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)"
                    + " values (?,'INTERNAL',?,'fixture-only',?,'ACTIVE',false,now(),now(),"
                    + "'SYSTEM',null,'test:ImUnattendedRecoveryTest','SYSTEM',null,'test:ImUnattendedRecoveryTest',0) on"
                    + " conflict do nothing",
                user,
                "im-user-" + user,
                "IM User");
        jdbc.update(
                "insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)"
                    + " values (?,?,?,'ACTIVE',now(),now()) on conflict do nothing",
                IDS.incrementAndGet(),
                user,
                target.tenantId());
        jdbc.update(
                "insert into"
                    + " sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)"
                    + " values (?,?,'SUPER_ADMIN','Fixture"
                    + " authority','INTERNAL','ACTIVE',now(),now()) on conflict do nothing",
                target.tenantId() + 1000,
                target.tenantId());
        jdbc.update(
                "insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values"
                    + " (?,?,?,?,now()) on conflict do nothing",
                IDS.incrementAndGet(),
                target.tenantId(),
                user,
                target.tenantId() + 1000);
        jdbc.update(
                "insert into sys_app_client(id,app_id,client_code,client_name,client_type,status)"
                    + " values (?,?,?,'IM Flow','ADMIN_WEB','ACTIVE') on conflict do nothing",
                target.sourceAppId() + 1000,
                target.sourceAppId(),
                appCode + "-web");
        var current =
                beans.getBean(IamAuthenticationService.class)
                        .createSecurityContext(
                                user,
                                target.tenantId(),
                                new AppContext(target.sourceAppId(), appCode, "IM Flow", 0));
        var issued =
                beans.getBean(RefreshSessionService.class)
                        .create(
                                new CreateRefreshSessionCommand(
                                        current, RefreshClientType.ADMIN_WEB, appCode + "-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        return issued.context().withSessionId(issued.sessionId());
    }

    private Long seedRoute(SecurityContext context) {
        return seedRoute(context, List.of());
    }

    private Long seedRoute(
            SecurityContext context,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        return seedRoute(
                context,
                MetadataOwner.tenant(context.appId(), context.tenantId()),
                bindings);
    }

    private Long seedRoute(
            SecurityContext context,
            MetadataOwner metadata,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        var now = Instant.now();
        Long definition = IDS.incrementAndGet(), release = IDS.incrementAndGet();
        beans.getBean(AgentDefinitionRepository.class)
                .insert(
                        AgentDefinition.create(
                                definition,
                                metadata,
                                "im-" + definition,
                                "IM Flow",
                                null,
                                context.actor().actorId(),
                                now));
        beans.getBean("agentTransactionOperations", TransactionOperations.class)
                .executeWithoutResult(
                        tx -> {
                            beans.getBean(AgentReleaseRepository.class)
                                    .insert(
                                            AgentRelease.stage(
                                                            release,
                                                            metadata,
                                                            definition,
                                                            1,
                                                            content(),
                                                            bindings,
                                                            "release-" + release,
                                                            "a".repeat(64),
                                                            context.actor().actorId(),
                                                            now)
                                                    .activate(
                                                            context.actor().actorId(),
                                                            now));
                            beans.getBean(AgentAliasRepository.class)
                                    .insert(
                                            new AgentAlias(
                                                    IDS.incrementAndGet(),
                                                    metadata,
                                                    definition,
                                                    "main",
                                                    release,
                                                    AgentAliasStatus.ACTIVE,
                                                    context.actor().actorId(),
                                                    now,
                                                    context.actor().actorId(),
                                                    now,
                                                    0));
                        });
        return definition;
    }

    private static AgentReleaseContent content() {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "fixture",
                Set.of("STRUCTURED_OUTPUT"),
                "Answer safely.",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(
                        Duration.ofDays(7),
                        Duration.ofDays(3),
                        Duration.ofDays(3),
                        Duration.ofDays(1)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                Set.of("admin-web"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                3,
                3,
                1,
                60000,
                8000,
                2000,
                32000,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ExternalBoundaries {
        @Bean
        io.saasforge.file.port.ObjectStoragePort storage() {
            return mock(io.saasforge.file.port.ObjectStoragePort.class);
        }

        @Bean(destroyMethod = "close")
        java.net.http.HttpClient fixtureHttpClient() {
            return java.net.http.HttpClient.newHttpClient();
        }

        @Bean
        org.springframework.beans.factory.SmartInitializingSingleton localBoundaryGuard(
                org.springframework.context.ConfigurableApplicationContext context) {
            return () -> assertLocalTransport(context);
        }

        @Bean
        io.saasforge.ai.port.AiModelProvider fixtureProvider(
                java.net.http.HttpClient fixtureHttpClient) {
            var actual =
                    io.saasforge.ai.adapter.provider.openaicompatible
                            .OpenAiCompatibleModelProvider.forLocalFunction(
                            "fixture",
                            fixtureHttpClient,
                            new tools.jackson.databind.json.JsonMapper(),
                            boundary.uri(""),
                            "fixture-only");
            return new io.saasforge.ai.port.AiModelProvider() {
                public String providerCode() {
                    return "fixture";
                }

                public Set<io.saasforge.ai.port.AiProviderCapability> capabilities() {
                    return Set.of(io.saasforge.ai.port.AiProviderCapability.STRUCTURED_OUTPUT);
                }

                public io.saasforge.ai.port.AiModelResponse generate(
                        io.saasforge.ai.port.AiModelRequest request) {
                    assertThat(
                                    org.springframework.transaction.support
                                            .TransactionSynchronizationManager
                                            .isActualTransactionActive())
                            .isFalse();
                    return actual.generate(request);
                }
            };
        }

        @Bean
        @org.springframework.context.annotation.Primary
        io.saasforge.app.im.channel.ImHttpTransport localReceiver() {
            return request -> {
                assertThat(
                                org.springframework.transaction.support
                                        .TransactionSynchronizationManager
                                        .isActualTransactionActive())
                        .isFalse();
                assertThat(request.uri())
                        .isEqualTo(java.net.URI.create("https://93.184.216.34/delivery"));
                assertThat(boundary).isNotNull();
                // Fail closed on every unexpected configured route; only this known request is
                // remapped.
                return new io.saasforge.app.im.channel.PinnedImHttpTransport()
                        .post(
                                new io.saasforge.app.im.channel.ImHttpTransport.Request(
                                        boundary.uri("/delivery"),
                                        List.of(java.net.InetAddress.getLoopbackAddress()),
                                        request.headers(),
                                        request.body(),
                                        request.timeout()));
            };
        }
    }

    static final class HttpBoundary implements AutoCloseable {
        final com.sun.net.httpserver.HttpServer server;
        final java.util.concurrent.ExecutorService executor =
                java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        final java.util.concurrent.atomic.AtomicInteger modelCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.List<String> deliveryBodies =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        final java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        volatile boolean accept;

        HttpBoundary() throws java.io.IOException {
            server =
                    com.sun.net.httpserver.HttpServer.create(
                            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            var nativeChat =
                    server.createContext(
                            "/chat/completions",
                            exchange -> {
                                try {
                                    modelCalls.incrementAndGet();
                                    new tools.jackson.databind.json.JsonMapper().readTree(exchange.getRequestBody());
                                    var json = new tools.jackson.databind.json.JsonMapper();
                                    var result =
                                            json.createObjectNode()
                                                    .put("id", "restart-model-receipt");
                                    result.putArray("choices")
                                            .addObject()
                                            .put("finish_reason", "stop")
                                            .putObject("message")
                                            .put("role", "assistant")
                                            .put(
                                                    "content",
                                                    "{\"output\":{\"text\":\"restart"
                                                        + " canonical\"}}");
                                    result.putObject("usage")
                                            .put("prompt_tokens", 12)
                                            .put("completion_tokens", 3);
                                    byte[] body = json.writeValueAsBytes(result);
                                    exchange.getResponseHeaders()
                                            .add("Content-Type", "application/json");
                                    exchange.sendResponseHeaders(200, body.length);
                                    exchange.getResponseBody().write(body);
                                } catch (Throwable error) {
                                    failure.set(error);
                                } finally {
                                    exchange.close();
                                }
                            });
            server.createContext("/v1/chat/completions", nativeChat.getHandler());
            server.createContext(
                    "/delivery",
                    exchange -> {
                        try {
                            byte[] raw = exchange.getRequestBody().readAllBytes();
                            var headers = exchange.getRequestHeaders();
                            var protocol =
                                    new io.saasforge.app.im.channel.ImSignedProtocol(
                                            Clock.systemUTC());
                            String channel = headers.getFirst("X-Im-Channel");
                            protocol.verify(
                                    java.util.Base64.getDecoder().decode(KEY),
                                    "delivery",
                                    "POST",
                                    channel,
                                    headers.getFirst("X-Im-Timestamp"),
                                    raw,
                                    headers.getFirst("X-Im-Signature"));
                            var json = new tools.jackson.databind.json.JsonMapper();
                            var request = json.readTree(raw);
                            assertThat(request.path("recipient").asText())
                                    .isEqualTo("restart-user");
                            assertThat(request.path("deliveryKey").asText())
                                    .isEqualTo(headers.getFirst("Idempotency-Key"));
                            deliveryBodies.add(
                                    new String(raw, java.nio.charset.StandardCharsets.UTF_8));
                            byte[] response =
                                    json.writeValueAsBytes(
                                            new io.saasforge.app.im.channel.ImHttpReceipt.Envelope(
                                                    request.path("deliveryKey").asText(),
                                                    accept
                                                            ? io.saasforge.im.port.ImDeliveryPort
                                                                    .Outcome.ACCEPTED
                                                            : io.saasforge.im.port.ImDeliveryPort
                                                                    .Outcome.RETRYABLE,
                                                    accept ? "restart-receipt" : null,
                                                    accept));
                            String time = Long.toString(Instant.now().getEpochSecond());
                            exchange.getResponseHeaders().add("X-Im-Timestamp", time);
                            exchange.getResponseHeaders()
                                    .add(
                                            "X-Im-Signature",
                                            protocol.sign(
                                                    java.util.Base64.getDecoder().decode(KEY),
                                                    "receipt",
                                                    "POST",
                                                    channel,
                                                    time,
                                                    response));
                            exchange.sendResponseHeaders(accept ? 200 : 503, response.length);
                            exchange.getResponseBody().write(response);
                        } catch (Throwable error) {
                            failure.set(error);
                        } finally {
                            exchange.close();
                        }
                    });
            server.start();
        }

        java.net.URI uri(String path) {
            return java.net.URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
        }

        public void close() {
            server.stop(0);
            executor.close();
        }
    }
}
