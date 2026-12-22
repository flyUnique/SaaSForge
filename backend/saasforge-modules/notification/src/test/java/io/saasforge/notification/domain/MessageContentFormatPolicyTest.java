package io.saasforge.notification.domain;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class MessageContentFormatPolicyTest {

    @ParameterizedTest
    @CsvSource({
            "INBOX,PLAIN_TEXT,true", "INBOX,MARKDOWN,true", "INBOX,HTML,false",
            "EMAIL,PLAIN_TEXT,true", "EMAIL,MARKDOWN,true", "EMAIL,HTML,true",
            "SMS,PLAIN_TEXT,true", "SMS,MARKDOWN,false", "SMS,HTML,false",
            "DINGTALK,PLAIN_TEXT,true", "DINGTALK,MARKDOWN,true", "DINGTALK,HTML,false"
    })
    void contentFormatCompatibilityIsExplicit(
            MessageChannel channel,
            MessageContentFormat format,
            boolean expected
    ) {
        assertThat(MessageContentFormatPolicy.supports(channel, format)).isEqualTo(expected);
    }
}
