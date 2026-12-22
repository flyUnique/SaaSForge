package io.saasforge.scheduledtask.adapter.scheduler.xxl;

public interface XxlJobAdminClient {

    XxlJobAdminResult add(XxlJobAdminJob job);

    XxlJobAdminResult update(String jobId, XxlJobAdminJob job);

    XxlJobAdminResult start(String jobId);

    XxlJobAdminResult stop(String jobId);

    XxlJobAdminResult remove(String jobId);
}
