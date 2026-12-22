package io.saasforge.sharelink.application;

public interface ResourceShareTokenHasher {

    String hash(String token);
}
