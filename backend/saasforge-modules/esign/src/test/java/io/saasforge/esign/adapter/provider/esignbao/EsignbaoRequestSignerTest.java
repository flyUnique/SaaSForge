package io.saasforge.esign.adapter.provider.esignbao;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EsignbaoRequestSignerTest {

    @Test
    void signsRequestWithStableCanonicalInput() {
        EsignbaoRequestSigner signer = new EsignbaoRequestSigner("secret");

        String signature = signer.sign("POST", "/v3/sign-flow/create?x=1", "{\"a\":1}".getBytes());

        assertThat(signature).isEqualTo("WSbqNDBWM9gkd6Kp1KpAZBJifYXGQWjnG+NAgwqJZNI=");
        assertThat(signature).isEqualTo(signer.sign("POST", "/v3/sign-flow/create?x=1", "{\"a\":1}".getBytes()));
        assertThat(signature).isNotEqualTo(signer.sign("POST", "/v3/sign-flow/create?x=2", "{\"a\":1}".getBytes()));
    }

    @Test
    void buildsOfficialCanonicalStringWithEmptyDateAndHeaders() {
        EsignbaoRequestSigner signer = new EsignbaoRequestSigner("secret");
        byte[] body = "{\"a\":1}".getBytes();

        assertThat(signer.canonicalString("POST", "/v3/sign-flow/create?x=1", body)).isEqualTo(
                "POST\n*/*\nu2y1xo30ZSlByvZSo2by2A==\napplication/json; charset=UTF-8\n\n/v3/sign-flow/create?x=1");
    }

    @Test
    void includesContentMd5InCanonicalInput() {
        EsignbaoRequestSigner signer = new EsignbaoRequestSigner("secret");

        String firstSignature = signer.sign("POST", "/v3/files/file-upload-url", new byte[] {1, 2, 3});
        String secondSignature = signer.sign("POST", "/v3/files/file-upload-url", new byte[] {1, 2, 4});

        assertThat(firstSignature).isNotEqualTo(secondSignature);
    }
}
