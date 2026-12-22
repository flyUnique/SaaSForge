package io.saasforge.common.http;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Shared deadline-bounded name lookup. Callers own address and endpoint authorization. */
public final class BoundedDnsLookup {
    private BoundedDnsLookup() { }
    public static List<InetAddress> resolve(String host, Duration timeout) throws Exception {
        var lookup = new FutureTask<InetAddress[]>(() -> InetAddress.getAllByName(host));
        Thread.startVirtualThread(lookup);
        try { return List.of(lookup.get(timeout.toNanos(), TimeUnit.NANOSECONDS)); }
        finally { lookup.cancel(true); }
    }
}
