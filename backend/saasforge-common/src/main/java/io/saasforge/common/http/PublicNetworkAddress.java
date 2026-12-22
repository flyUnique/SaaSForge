package io.saasforge.common.http;

import java.net.InetAddress;

/** Shared public destination classification for pinned outbound HTTP transports. */
public final class PublicNetworkAddress {
    private PublicNetworkAddress() { }
    public static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 255;
            int second = bytes[1] & 255;
            return first != 0 && first != 127 && first < 224
                    && !(first == 100 && second >= 64 && second <= 127)
                    && !(first == 169 && second == 254)
                    && !(first == 198 && (second == 18 || second == 19))
                    && !(first == 192 && second == 0 && ((bytes[2] & 255) == 0 || (bytes[2] & 255) == 2))
                    && !(first == 192 && second == 88 && (bytes[2] & 255) == 99)
                    && !(first == 198 && second == 51 && (bytes[2] & 255) == 100)
                    && !(first == 203 && second == 0 && (bytes[2] & 255) == 113);
        }
        return bytes.length == 16 && (bytes[0] & 0xe0) == 0x20
                && !((bytes[0] & 255) == 0x20 && (bytes[1] & 255) == 2)
                && !((bytes[0] & 255) == 0x20 && (bytes[1] & 255) == 1 && (bytes[2] & 255) < 2)
                && !((bytes[0] & 255) == 0x20 && (bytes[1] & 255) == 1
                    && (bytes[2] & 255) == 0x0d && (bytes[3] & 255) == 0xb8)
                && !((bytes[0] & 255) == 0x3f && (bytes[1] & 255) == 0xff);
    }

}
