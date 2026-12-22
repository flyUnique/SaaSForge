package io.saasforge.app.web.page;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PageResultTest {

    @Test
    void calculatesTotalPagesAndNextPageState() {
        PageResult<String> result = PageResult.of(List.of("order-21"), 41L, PageRequest.of(2, 20));

        assertThat(result.items()).containsExactly("order-21");
        assertThat(result.total()).isEqualTo(41L);
        assertThat(result.pageNo()).isEqualTo(2);
        assertThat(result.pageSize()).isEqualTo(20);
        assertThat(result.totalPages()).isEqualTo(3L);
        assertThat(result.hasNext()).isTrue();
    }

    @Test
    void returnsZeroPagesForEmptyResults() {
        PageResult<String> result = PageResult.of(List.of(), 0L, PageRequest.of(1, 20));

        assertThat(result.totalPages()).isZero();
        assertThat(result.hasNext()).isFalse();
    }

    @Test
    void calculatesTotalPagesWithoutOverflowForLargeTotals() {
        PageResult<String> result = PageResult.of(List.of("item-1"), Long.MAX_VALUE, PageRequest.of(1, 100));

        assertThat(result.totalPages()).isEqualTo(92_233_720_368_547_759L);
        assertThat(result.hasNext()).isTrue();
    }
}
