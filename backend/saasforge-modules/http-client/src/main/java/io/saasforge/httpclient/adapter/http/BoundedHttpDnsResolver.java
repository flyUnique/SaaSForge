package io.saasforge.httpclient.adapter.http;
import io.saasforge.httpclient.port.HttpDnsResolver;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import io.saasforge.common.http.BoundedDnsLookup;
public final class BoundedHttpDnsResolver implements HttpDnsResolver {
    @Override public List<InetAddress> resolve(String host, Duration timeout) throws Exception {
        return BoundedDnsLookup.resolve(host,timeout);
    }
}
