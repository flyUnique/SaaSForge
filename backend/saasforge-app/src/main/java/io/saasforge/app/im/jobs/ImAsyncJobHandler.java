package io.saasforge.app.im.jobs;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.im.core.ImScope;
import java.time.Clock;
import java.util.Map;
import java.util.function.BiConsumer;

/** Generic worker owns job execution; IM owns only the scoped business progression. */
public final class ImAsyncJobHandler implements AsyncJobHandler {
    private final ImDurableWorkScheduler.Kind kind;
    private final ImDurableWorkScheduler work;
    private final BiConsumer<ImScope,Long> tick;
    private final Clock clock;
    public ImAsyncJobHandler(ImDurableWorkScheduler.Kind kind, ImDurableWorkScheduler work,
            BiConsumer<ImScope,Long> tick, Clock clock) {
        this.kind=kind; this.work=work; this.tick=tick; this.clock=clock;
    }
    @Override public String jobType() { return ImDurableWorkScheduler.jobType(kind); }
    @Override public AsyncJobResult handle(AsyncJob job) {
        var before=work.validate(job,kind);
        if(!before.finished()) { tick.accept(before.scope(),before.id()); }
        var after=work.read(before.scope(),kind,before.id());
        if(after.finished()) { return AsyncJobResult.success(Map.of("workId",after.id().toString(),"kind",kind.name())); }
        var earliest=clock.instant().plusSeconds(1);
        return AsyncJobResult.rescheduleAt(after.nextAt().isAfter(earliest)?after.nextAt():earliest,
                Map.of("workId",after.id().toString(),"kind",kind.name()));
    }
}
