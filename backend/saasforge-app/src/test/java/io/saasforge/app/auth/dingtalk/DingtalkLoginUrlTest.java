package io.saasforge.app.auth.dingtalk;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingtalkLoginUrlTest {
    @Test
    void readsTheExistingCompanyLinkAndUsesItsApplicationEntryForBothCallbacks() {
        var link = DingtalkLoginUrl.parse(url("https://console.example.test/", ""));
        assertThat(link.scanPage()).hasToString("https://sso.example.test/login-ding.html#/login");
        assertThat(link.applicationBase()).hasToString("https://console.example.test/");
        assertThat(link.channel()).isEqualTo("company");
        assertThat(link.externalAppId()).isEqualTo("registered-app");
        assertThat(DingtalkLoginUrl.parse(url("http://127.0.0.1:15173/", "")).applicationBase())
                .hasToString("http://127.0.0.1:15173/");
    }

    @Test
    void rejectsAmbiguousOrUnsafeRedirectConfigurationWithoutGuessingFromRequestHeaders() {
        for (String entry : new String[]{"http://public.example.test/", "https://user:private@example.test/",
                "https://console.example.test/?token=private", "https://console.example.test/#private",
                "https://console.example.test/no-trailing-slash", "https://console.example.test/one/../"}) {
            assertThatThrownBy(() -> DingtalkLoginUrl.parse(url(entry, "")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("private");
        }
        for (String extra : new String[]{"&url=https%3A%2F%2Fevil.test%2F", "&%75rl=https%3A%2F%2Fevil.test%2F",
                "&access_token=private", "&appid=another-app"}) {
            assertThatThrownBy(() -> DingtalkLoginUrl.parse(url("https://console.example.test/", extra)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("private");
        }
        assertThatThrownBy(() -> DingtalkLoginUrl.parse(URI.create("https://sso.example.test/login-ding.html#/login")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static URI url(String entry, String extra) {
        return URI.create("https://sso.example.test/login-ding.html?url=" + URLEncoder.encode(entry, StandardCharsets.UTF_8)
                + "&channel=company&appid=registered-app" + extra + "#/login");
    }
}
