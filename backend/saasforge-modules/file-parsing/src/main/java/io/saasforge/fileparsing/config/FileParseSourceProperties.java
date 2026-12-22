package io.saasforge.fileparsing.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;
import java.util.Set;

/** Host registration is server configuration; caller payloads cannot alter network policy. */
@ConfigurationProperties("saasforge.file-parsing.source")
public class FileParseSourceProperties {
    private Set<String> allowedHosts = Set.of();
    private long maximumBytes = 10L * 1024 * 1024;
    private Duration timeout = Duration.ofSeconds(15);
    private int maximumRedirects = 3;
    public Set<String> getAllowedHosts() { return allowedHosts; }
    public void setAllowedHosts(Set<String> value) { allowedHosts = value == null ? Set.of() : Set.copyOf(value); }
    public long getMaximumBytes() { return maximumBytes; }
    public void setMaximumBytes(long value) { maximumBytes = value; }
    public Duration getTimeout() { return timeout; }
    public void setTimeout(Duration value) { timeout = value; }
    public int getMaximumRedirects() { return maximumRedirects; }
    public void setMaximumRedirects(int value) { maximumRedirects = value; }
}
