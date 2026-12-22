package io.saasforge.ledger;

import io.saasforge.ledger.core.LedgerService;
import io.saasforge.reporting.domain.formula.ReportScalar;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LedgerLimitsTest {
    @Test void enforcesBudgetsExpiryParametersAndMixedCurrencyTotals() {
        var source = new LedgerServiceTest.Source();
        var store = new LedgerServiceTest.MemoryStore();
        var ids = new AtomicLong();
        var tiny = new LedgerService(List.of(LedgerServiceTest.definition()), List.of(source), List.of(), store,
                LedgerServiceTest.CLOCK, ids::incrementAndGet, 2, 8192, 1);
        var context = LedgerServiceTest.context(1, 2, 3);
        assertThatThrownBy(() -> tiny.query(context, "sample", "1", Map.of(), List.of(), "overflow"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_ROW_LIMIT"));
        var service = new LedgerService(List.of(LedgerServiceTest.definition()), List.of(source), List.of(), store,
                LedgerServiceTest.CLOCK, ids::incrementAndGet, 100, 8192, 1);
        assertThatThrownBy(() -> service.query(context, "sample", "1", Map.of("__appId", ReportScalar.text("9")), List.of(), "injection"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_QUERY_INVALID"));
        source.rows = List.of(LedgerServiceTest.row("1", "5.1", "HKD", null), LedgerServiceTest.row("2", "7.2", "USD", null));
        var result = service.query(context, "sample", "1", Map.of(), List.of("currency"), "mixed");
        assertThat(result.totals().get("amount")).isEqualTo(ReportScalar.nullValue());
        assertThat(result.rows()).hasSize(2);
        assertThat(result.rows().getFirst().metrics().get("amount")).isEqualTo(ReportScalar.number("5.1"));
        var expired = new LedgerService(List.of(LedgerServiceTest.definition()), List.of(source), List.of(), store,
                Clock.offset(LedgerServiceTest.CLOCK, Duration.ofHours(1)), ids::incrementAndGet, 100, 8192, 1);
        assertThatThrownBy(() -> expired.view(context, result.viewId(), 1, 20)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_UNAVAILABLE"));
        assertThatThrownBy(() -> service.view(context.withSessionId(null), result.viewId(), 1, 20)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_ACCESS_DENIED"));
        assertThatThrownBy(() -> service.view(context, result.viewId(), 1, 101)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_PAGE_INVALID"));
    }
}
