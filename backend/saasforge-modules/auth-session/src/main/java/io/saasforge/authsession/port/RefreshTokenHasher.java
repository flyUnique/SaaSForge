package io.saasforge.authsession.port;

public interface RefreshTokenHasher {

    String hash(String refreshToken);
}
