package io.saasforge.app.ledger;

import io.saasforge.app.ledger.web.LedgerController;
import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.ledger.core.LedgerModel;
import io.saasforge.ledger.core.LedgerService;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LedgerControllerTest {
    @Test void returnsUnavailableWhenServiceIsAbsent() throws Exception {
        var factory = new StaticListableBeanFactory();
        var mvc = MockMvcBuilders.standaloneSetup(new LedgerController(factory.getBeanProvider(LedgerService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(get("/api/v1/ledgers")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("LEDGER_UNAVAILABLE"));
    }

    @Test void preservesStringIdsDecimalPrecisionAndRejectsUnknownQueryFields() throws Exception {
        var service = mock(LedgerService.class);
        var definition = new LedgerDefinition("app", "sample", "1", "Sample", "fixture", null,
                List.of(new ReportColumn("amount", ReportValueType.NUMBER), new ReportColumn("id", ReportValueType.TEXT)),
                "id", List.of(), List.of(), Map.of(), null);
        var page = new LedgerModel.Page(9007199254740993L, 9007199254740994L, definition, List.of(), List.of(),
                List.of(new LedgerModel.ResultRow("r0", Map.of("amount", ReportScalar.number("9007199254740993.25")), Map.of(), false, false)),
                Map.of(), 1, 1, 20, Instant.EPOCH, Instant.EPOCH.plusSeconds(3600));
        when(service.view(any(), eq(9007199254740993L), eq(1), eq(20))).thenReturn(page);
        var factory = new StaticListableBeanFactory();
        factory.addBean("ledger", service);
        var mvc = MockMvcBuilders.standaloneSetup(new LedgerController(factory.getBeanProvider(LedgerService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        io.saasforge.security.SecurityContextHolder.setContext(context());
        try {
            mvc.perform(get("/api/v1/ledger-views/9007199254740993")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.viewId").value("9007199254740993"))
                    .andExpect(jsonPath("$.data.rows[0].values.amount.value").value("9007199254740993.25"))
                    .andExpect(jsonPath("$.data.definition.sourceKey").doesNotExist())
                    .andExpect(jsonPath("$.data.total").value("1"));
            mvc.perform(post("/api/v1/ledgers/sample/queries").contentType(MediaType.APPLICATION_JSON).content("""
                    {"version":"1","parameters":{},"groupBy":[],"idempotencyKey":"key","tenantId":"9"}
                    """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("LEDGER_QUERY_INVALID"));
            mvc.perform(post("/api/v1/ledgers/sample/queries").contentType(MediaType.APPLICATION_JSON).content("""
                    {"version":"1","version":"2","parameters":{},"groupBy":[],"idempotencyKey":"key"}
                    """)).andExpect(status().isBadRequest());
        } finally { io.saasforge.security.SecurityContextHolder.clear(); }
    }
    private static io.saasforge.security.SecurityContext context() {
        return new io.saasforge.security.SecurityContext(new io.saasforge.security.TenantContext(2L, "t", "BUSINESS", "T", 0L),
                new io.saasforge.security.AppContext(1L, "app", "A", 0L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 3L, "User", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of("ledger:query:read"), List.of(), "trace").withSessionId(4L);
    }
}
