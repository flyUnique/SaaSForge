package io.saasforge.file.adapter.persistence.mybatis;

import io.saasforge.file.port.FileObjectDeletionRepository;
import io.saasforge.security.ExecutionScope;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class MybatisFileObjectDeletionRepository implements FileObjectDeletionRepository {
    private final FileObjectDeletionMapper mapper;
    public MybatisFileObjectDeletionRepository(FileObjectDeletionMapper mapper) { this.mapper=Objects.requireNonNull(mapper); }
    public List<Pending> findPending(Long tenantId,Long appId,Instant cutoff,Instant afterTime,Long afterId,int limit) {
        ExecutionScope.APP.validate(tenantId,appId);
        if((afterTime==null)!=(afterId==null)) throw new IllegalArgumentException("complete cleanup cursor required");
        if(limit<1 || limit>1000) throw new IllegalArgumentException("bounded cleanup batch required");
        return mapper.findPending(tenantId,appId,Objects.requireNonNull(cutoff),afterTime,afterId,limit);
    }
    public boolean isPending(Long tenantId,Long appId,Long fileId) {
        ExecutionScope.APP.validate(tenantId,appId);
        return mapper.pending(tenantId,appId,fileId)==1;
    }
    public void completed(Long tenantId,Long appId,Long fileId,Long jobId,Instant now) {
        ExecutionScope.APP.validate(tenantId,appId);
        if(jobId==null || jobId<=0) throw new IllegalArgumentException("actual cleanup job required");
        if(mapper.completed(tenantId,appId,fileId,jobId,now)!=1) throw new IllegalStateException("file cleanup intent changed");
    }
}
