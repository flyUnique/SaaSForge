package io.saasforge.sandbox.port;

import java.io.IOException;
import java.io.InputStream;

public interface SandboxArtifactSource extends AutoCloseable {

    InputStream openStream() throws IOException;

    long sizeBytes();

    String digest();

    @Override
    void close() throws IOException;
}
