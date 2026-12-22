package io.saasforge.scheduledtask.adapter.scheduler.xxl;

public record XxlJobAdminJob(
        int jobGroup,
        String jobDesc,
        String author,
        String scheduleType,
        String scheduleConf,
        String misfireStrategy,
        String executorRouteStrategy,
        String executorHandler,
        String executorParam,
        String executorBlockStrategy,
        int executorTimeout,
        int executorFailRetryCount
) {
}
