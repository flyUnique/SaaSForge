package io.saasforge.fileparsing.port.tooldebug;

import io.saasforge.file.domain.FileAsset;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Session;
import io.saasforge.security.SecurityContext;
import java.net.URI;
import java.time.Instant;
import java.util.Set;

public interface ToolDebugFilePort {
    int MAXIMUM_BYTES=20*1024*1024;
    long MAXIMUM_RUN_BYTES=64L*1024*1024;
    record Uploaded(Artifact artifact,FileAsset file) { }
    Uploaded upload(SecurityContext current,Session session,String filename,String contentType,byte[] bytes,Set<String> allowedTypes,long maximum);
    Artifact store(SecurityContext requester,Run run,int jobAttempt,String role,String contentType,byte[] bytes,Runnable fence);
    void requireAvailable(SecurityContext current,Artifact artifact,boolean lock);
    byte[] read(SecurityContext current,Artifact artifact,int maximum);
    URI processingUrl(SecurityContext execution,Artifact artifact,Instant deadline);
}
