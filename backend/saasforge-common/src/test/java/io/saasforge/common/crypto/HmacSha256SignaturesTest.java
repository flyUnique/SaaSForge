package io.saasforge.common.crypto;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacSha256SignaturesTest {
    @Test
    void matchesRfc4231AndPreservesBase64UrlContract() {
        byte[] key = new byte[20];
        Arrays.fill(key, (byte) 0x0b);
        byte[] expected = HexFormat.of().parseHex("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7");
        assertThat(HmacSha256Signatures.signBytes(key, "Hi There")).isEqualTo(expected);
        assertThat(HmacSha256Signatures.signBase64Url(key, "Hi There"))
                .isEqualTo(Base64.getUrlEncoder().withoutPadding().encodeToString(expected));
        assertThatThrownBy(() -> HmacSha256Signatures.signBytes(new byte[0], "input")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HmacSha256Signatures.signBytes(null, "input")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HmacSha256Signatures.signBytes(key, null)).isInstanceOf(NullPointerException.class);
    }
}
