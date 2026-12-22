package io.saasforge.httpclient.port;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
@FunctionalInterface
public interface HttpDnsResolver { List<InetAddress> resolve(String host, Duration timeout) throws Exception; }
