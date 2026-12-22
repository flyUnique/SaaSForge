package io.saasforge.fileparsing.adapter.source;

import io.saasforge.file.adapter.http.HttpFileContentDownloader;
import io.saasforge.fileparsing.port.FileParseUrlDownloader;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

/** File-parsing port wrapper over the shared, bounded and DNS-pinned downloader. */
public final class HttpFileParseUrlDownloader implements FileParseUrlDownloader {
    private final HttpFileContentDownloader downloader;

    public HttpFileParseUrlDownloader(Policy policy) {
        downloader = new HttpFileContentDownloader(new HttpFileContentDownloader.Policy(policy.allowedHosts(),
                policy.maximumBytes(), policy.timeout(), policy.maximumRedirects(), policy.allowPrivateNetwork()));
    }

    @Override public Download download(URI source) {
        var result = downloader.download(source);
        return new Download(result.contentType(), result.bytes());
    }

    public record Policy(Set<String> allowedHosts, long maximumBytes, Duration timeout, int maximumRedirects, boolean allowPrivateNetwork) {
        public Policy {
            var validated = new HttpFileContentDownloader.Policy(allowedHosts, maximumBytes, timeout, maximumRedirects, allowPrivateNetwork);
            allowedHosts = validated.allowedHosts();
        }
    }
}
