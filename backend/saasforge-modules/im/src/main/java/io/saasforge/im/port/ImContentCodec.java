package io.saasforge.im.port;

import io.saasforge.im.core.ImContent;

/** Ordinary JSON representation and stable request fingerprint for IM content. */
public interface ImContentCodec {
    String encode(ImContent content);
    ImContent decode(String content);
    String fingerprint(Object canonicalRequest);
}
