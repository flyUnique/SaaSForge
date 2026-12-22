package io.saasforge.app.retention;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.security.ExecutionScope;
import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.jdbc.core.JdbcTemplate;

/** A real claimed execution is required when persisting cleanup checkpoints. */
public final class RetentionJobFixture {
    private RetentionJobFixture() { }

    public static Long running(JdbcTemplate jdbc, Clock clock, ExecutionScope scope, Long sourceAppId) {
        scope.validate(1L, sourceAppId);
        Long id = MybatisPlusIdGenerator.nextId();
        var now = Timestamp.from(clock.instant());
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,requested_by_type,job_type,
                    biz_type,biz_id,trigger_mode,status,max_attempts,attempts,next_run_at,created_at,updated_at)
                values(?,1,?,?,'SYSTEM','data_retention_cleanup','data_retention',?,'SCHEDULED','RUNNING',3,1,?,?,?)
                """,id,sourceAppId,scope.name(),"test-execution-"+id,now,now,now);
        return id;
    }
}
