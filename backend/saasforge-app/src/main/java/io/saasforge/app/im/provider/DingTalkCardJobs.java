package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.im.core.ImScope;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;

public final class DingTalkCardJobs implements AsyncJobHandler, AsyncJobReconciliationContributor {
    private static final ImProviderJobScheduler.Kind KIND = ImProviderJobScheduler.Kind.IM_DINGTALK_CARD;

    private final DingTalkCardStore cards;
    private final DingTalkCardDelivery delivery;
    private final ImProviderJobScheduler jobs;
    private final ImApplicationPolicy policy;
    private final Clock clock;
    private final Duration cadence;
    private long recoveryCursor;
    private long expiryCursor;

    DingTalkCardJobs(DingTalkCardStore cards, DingTalkCardDelivery delivery, ImProviderJobScheduler jobs,
            ImApplicationPolicy policy, Clock clock, Duration cadence) {
        if (cadence.isNegative() || cadence.isZero()) { throw new IllegalArgumentException("Card cadence must be positive"); }
        this.cards = cards;
        this.delivery = delivery;
        this.jobs = jobs;
        this.policy = policy;
        this.clock = clock;
        this.cadence = cadence;
    }

    public void scheduleForRegistration(ImScope scope, Long dispatch) {
        if (cards.eligibleDispatch(scope, dispatch)) { jobs.ensure(KIND, scope, dispatch, clock.instant()); }
    }

    @Override public String jobType() { return KIND.name(); }

    @Override public AsyncJobResult handle(AsyncJob job) {
        Long dispatch;
        try {
            dispatch = ImProviderJobScheduler.reference(KIND, job);
        } catch (IllegalArgumentException invalid) {
            return AsyncJobResult.permanentFailure("IM_DINGTALK_CARD_JOB_INVALID");
        }
        if (!jobs.current(job)) { return AsyncJobResult.permanentFailure("IM_DINGTALK_CARD_JOB_STALE"); }
        var scope = new ImScope(job.tenantId(), job.sourceAppId());
        if (!policy.isOperationalScope(scope)) {
            return AsyncJobResult.rescheduleAt(clock.instant().plusSeconds(15), Map.of());
        }
        var next = delivery.advance(scope, dispatch, cadence, () -> jobs.current(job));
        return next == null ? AsyncJobResult.success(Map.of()) : AsyncJobResult.rescheduleAt(next, Map.of());
    }

    @Override public synchronized void reconcile(int limit) {
        if (limit <= 0) { return; }
        var now = clock.instant();
        var expired = cards.expiredCards(now, expiryCursor, limit);
        expiryCursor = expired.size() < limit ? 0 : expired.getLast().dispatch();
        for (var card : expired) {
            if (policy.isOperationalScope(card.scope())) { cards.recover(card.scope(), card.dispatch(), now); }
        }
        var pending = cards.recoveryCandidates(now, recoveryCursor, limit);
        recoveryCursor = pending.size() < limit ? 0 : pending.getLast().dispatch();
        for (var route : pending) {
            if (policy.isOperationalScope(route.scope())) { jobs.ensure(KIND, route.scope(), route.dispatch(), now); }
        }
    }
}
