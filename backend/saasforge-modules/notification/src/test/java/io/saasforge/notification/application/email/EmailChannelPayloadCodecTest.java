package io.saasforge.notification.application.email;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EmailChannelPayloadCodecTest {

    private final EmailChannelPayloadCodec codec = new EmailChannelPayloadCodec();

    @Test
    void roundTripsEmailChannelPayloadSnapshot() {
        EmailChannelPayloadSnapshot snapshot = new EmailChannelPayloadSnapshot(
                1,
                EmailContentType.HTML,
                EmailSignatureMode.ACCOUNT_DEFAULT,
                9101L,
                List.of(new EmailInlineImageSnapshot(
                        "signature-logo",
                        "FILE_EMAIL_LOGO",
                        "logo.png",
                        "image/png",
                        96L,
                        "sha-logo",
                        "message_channel_account",
                        "9101",
                        "email_signature_image"
                )),
                List.of(new EmailAttachmentSnapshot(
                        "STATIC_FILE",
                        "FILE_GUIDE",
                        "guide.pdf",
                        "application/pdf",
                        128L,
                        "sha-guide",
                        true,
                        "message_template",
                        "2001",
                        "email_attachment",
                        "RESOLVED",
                        null
                ))
        );

        String encoded = codec.encode(snapshot);
        EmailChannelPayloadSnapshot decoded = codec.decode(encoded);

        assertThat(encoded).contains("\"channelAccountId\":\"9101\"");
        assertThat(encoded).contains("\"inlineImages\"");
        assertThat(decoded).isEqualTo(snapshot);
    }

    @Test
    void decodesBlankPayloadAsEmptyEmailSnapshot() {
        EmailChannelPayloadSnapshot snapshot = codec.decode("{}");

        assertThat(snapshot.version()).isEqualTo(1);
        assertThat(snapshot.contentType()).isNull();
        assertThat(snapshot.signatureMode()).isEqualTo(EmailSignatureMode.NONE);
        assertThat(snapshot.attachments()).isEmpty();
    }
}
