package io.saasforge.common.text;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PinyinCodeGeneratorTest {

    @Test
    void generatesUppercasePinyinCodeForChineseText() {
        assertThat(PinyinCodeGenerator.generate("风险部", "text must produce a code"))
                .isEqualTo("FENGXIANBU");
    }

    @Test
    void appendsIncrementingSuffixWhenCodeAlreadyExists() {
        assertThat(PinyinCodeGenerator.generateUnique(
                "风险部",
                Set.of("FENGXIANBU", "FENGXIANBU_2"),
                "text must produce a code"
        )).isEqualTo("FENGXIANBU_3");
    }

    @Test
    void generatesLimitedUppercaseInitialsForChineseText() {
        assertThat(PinyinCodeGenerator.generateInitials("深圳市星河跨境服务有限公司", 2, "text must produce initials"))
                .isEqualTo("SZ");
    }
}
