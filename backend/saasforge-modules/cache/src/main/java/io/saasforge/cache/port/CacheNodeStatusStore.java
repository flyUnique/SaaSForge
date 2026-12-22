package io.saasforge.cache.port;

import io.saasforge.cache.core.CacheNodeStatus;
import java.util.List;

public interface CacheNodeStatusStore { void write(CacheNodeStatus status); List<CacheNodeStatus> readFresh(); }
