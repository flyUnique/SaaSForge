package io.saasforge.iam.application;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PinyinOrganizationCodeGeneratorTest {

    @Test
    void generatesUppercasePinyinForChineseOrganizationName() {
        OrganizationCodeGenerator generator = new PinyinOrganizationCodeGenerator();

        assertThat(generator.generate("风险部", Set.of())).isEqualTo("FENGXIANBU");
    }

    @Test
    void appendsIncrementingSuffixWhenPinyinCodeAlreadyExists() {
        OrganizationCodeGenerator generator = new PinyinOrganizationCodeGenerator();

        assertThat(generator.generate("风险部", Set.of("FENGXIANBU", "FENGXIANBU_2")))
                .isEqualTo("FENGXIANBU_3");
    }
}
