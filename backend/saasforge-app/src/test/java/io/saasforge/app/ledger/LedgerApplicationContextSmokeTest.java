package io.saasforge.app.ledger;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.ledger.core.LedgerService;
import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.ledger.core.LedgerModel;
import io.saasforge.ledger.core.LedgerErrors;
import io.saasforge.ledger.port.LedgerSource;
import io.saasforge.ledger.port.LedgerEvidenceResolver;
import io.saasforge.ledger.port.LedgerStore;
import io.saasforge.app.ledger.web.LedgerController;
import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.TenantContext;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false", "saasforge.ai.enabled=false", "saasforge.sandbox.enabled=false"})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class LedgerApplicationContextSmokeTest {
    @Container static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", PG::getJdbcUrl);
        properties.add("spring.datasource.username", PG::getUsername);
        properties.add("spring.datasource.password", PG::getPassword);
    }
    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Test void loadsProductionAssemblyAndScopedSchemaWithoutBusinessDefinitions() {
        assertThat(context.getBean(LedgerService.class)).isNotNull();
        assertThat(context.getBean(LedgerStore.class)).isNotNull();
        assertThat(context.getBean(LedgerController.class)).isNotNull();
        assertThat(jdbc.queryForObject("select count(*) from ledger_snapshot", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sys_permission where metadata_scope='GLOBAL' and permission_code like 'ledger:%'", Long.class))
                .isEqualTo(3);
    }

    @Test
    @Transactional
    void queriesDrillsAndTracesThroughHttpWithTheProductionStore() throws Exception {
        var allowed = new AtomicBoolean(true);
        var clock = Clock.fixed(Instant.parse("2026-09-20T00:00:00Z"), ZoneOffset.UTC);
        var definition = new LedgerDefinition("fixture", "sample", "1", "Sample", "fixture", null,
                List.of(new ReportColumn("id", ReportValueType.TEXT), new ReportColumn("currency", ReportValueType.TEXT),
                        new ReportColumn("amount", ReportValueType.NUMBER), new ReportColumn("revision", ReportValueType.TEXT)),
                "id", List.of("currency"),
                List.of(new LedgerDefinition.Metric("sum", "Amount", LedgerDefinition.Aggregate.SUM, "amount", Set.of("currency"))),
                Map.of(), new LedgerDefinition.SourceMapping("fixture", "record", "id", "revision"));
        LedgerSource source = new LedgerSource() {
            @Override public String key() { return "fixture"; }
            @Override public void authorize(SecurityContext security, LedgerDefinition selected, Map<String, ReportScalar> parameters) {
                if (!allowed.get()) throw LedgerErrors.denied();
            }
            @Override public LedgerModel.Loaded load(SecurityContext security, LedgerDefinition selected,
                                                      Map<String, ReportScalar> parameters, int maximumRows) {
                return new LedgerModel.Loaded(List.of(new ReportRow(Map.of("id", ReportScalar.text("row-1"),
                        "currency", ReportScalar.text("HKD"), "amount", ReportScalar.number("9007199254740993.25"),
                        "revision", ReportScalar.text("revision-1")))), "source-1", clock.instant());
            }
        };
        LedgerEvidenceResolver resolver = new LedgerEvidenceResolver() {
            @Override public String key() { return "fixture"; }
            @Override public boolean canRead(SecurityContext security, LedgerModel.EvidenceRef reference) { return allowed.get(); }
            @Override public LedgerModel.Lineage resolve(SecurityContext security, LedgerModel.EvidenceRef reference, int maximumNodes) {
                return new LedgerModel.Lineage(reference,
                        List.of(new LedgerModel.EvidenceNode(reference, "Fixture source", "record", clock.instant(), null)), List.of(), false);
            }
        };
        var ids = new AtomicLong(9007199254740992L);
        var service = new LedgerService(List.of(definition), List.of(source), List.of(resolver),
                context.getBean(LedgerStore.class), clock, ids::incrementAndGet, 10000, 8 * 1024 * 1024, 24);
        var factory = new StaticListableBeanFactory();
        factory.addBean("ledger", service);
        var mvc = MockMvcBuilders.standaloneSetup(new LedgerController(factory.getBeanProvider(LedgerService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        var json = new tools.jackson.databind.json.JsonMapper();
        SecurityContextHolder.setContext(security(2L));
        try {
            String query = """
                    {"version":"1","parameters":{},"groupBy":["currency"],"idempotencyKey":"http-flow"}
                    """;
            var rootResponse = mvc.perform(post("/api/v1/ledgers/sample/queries").contentType(MediaType.APPLICATION_JSON).content(query))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totals.sum.value").value("9007199254740993.25"))
                    .andReturn().getResponse().getContentAsString();
            String rootViewId = json.readTree(rootResponse).path("data").path("viewId").asText();
            mvc.perform(post("/api/v1/ledgers/sample/queries").contentType(MediaType.APPLICATION_JSON).content(query))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.viewId").value(rootViewId));
            var leafResponse = mvc.perform(post("/api/v1/ledger-views/{id}/drill", rootViewId)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"rowKey\":\"g0\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.rows[0].values.amount.value").value("9007199254740993.25"))
                    .andReturn().getResponse().getContentAsString();
            String leafViewId = json.readTree(leafResponse).path("data").path("viewId").asText();
            mvc.perform(get("/api/v1/ledger-views/{id}", leafViewId).param("pageNo", "1").param("pageSize", "1"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value("1"));
            mvc.perform(get("/api/v1/ledger-views/{id}/rows/r0/lineage", leafViewId))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.root.version").value("revision-1"));
            SecurityContextHolder.setContext(security(9L));
            mvc.perform(get("/api/v1/ledger-views/{id}", leafViewId)).andExpect(status().isNotFound());
            SecurityContextHolder.setContext(security(2L));
            allowed.set(false);
            mvc.perform(get("/api/v1/ledger-views/{id}", leafViewId)).andExpect(status().isForbidden());
        } finally {
            SecurityContextHolder.clear();
        }
    }

    private static SecurityContext security(Long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(1L, "fixture", "Fixture", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 3L, "User", "INTERNAL"),
                Set.of(), Set.of("ledger:query:run", "ledger:query:read", "ledger:lineage:read"), List.of(), "fixture-trace").withSessionId(4L);
    }
}
