package io.saasforge.pdf;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.assertj.core.api.Assertions.assertThat;

class PdfPropertiesTest {

    @Test
    void declaresRuntimeOnlyPdfProperties() {
        assertThat(PdfProperties.class.getDeclaredFields())
                .extracting(Field::getName)
                .containsExactlyInAnyOrder("strictUnknownFields", "appearanceFontPath");

        PdfProperties properties = new PdfProperties();
        assertThat(properties.isStrictUnknownFields()).isFalse();
        assertThat(properties.getAppearanceFontPath()).isNull();
    }
}
