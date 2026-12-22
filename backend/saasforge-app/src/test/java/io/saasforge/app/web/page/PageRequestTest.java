package io.saasforge.app.web.page;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PageRequestTest {

    @Test
    void createsDefaultPageRequestWhenParametersAreMissing() {
        PageRequest request = PageRequest.of(null, null);

        assertThat(request.pageNo()).isEqualTo(1);
        assertThat(request.pageSize()).isEqualTo(20);
        assertThat(request.offset()).isZero();
    }

    @Test
    void calculatesOffsetFromOneBasedPageNumber() {
        PageRequest request = PageRequest.of(3, 50);

        assertThat(request.offset()).isEqualTo(100);
    }

    @Test
    void rejectsInvalidPageNumbersAndSizes() {
        assertThatThrownBy(() -> PageRequest.of(0, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pageNo");
        assertThatThrownBy(() -> PageRequest.of(1, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pageSize");
        assertThatThrownBy(() -> PageRequest.of(1, 101))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pageSize");
    }
}
