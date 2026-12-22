package io.saasforge.common.id;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MybatisPlusIdGeneratorTest {

    @Test
    void generatesNumericTrendIncreasingIdUsingMybatisPlusAssignIdGenerator() {
        Object first = MybatisPlusIdGenerator.nextId();
        Object second = MybatisPlusIdGenerator.nextId();

        assertThat(first).isInstanceOf(Long.class);
        assertThat(second).isInstanceOf(Long.class);
        assertThat((Long) second).isGreaterThan((Long) first);
    }
}
