ALTER TABLE scheduled_task_schedule
    DROP CONSTRAINT scheduled_task_schedule_scheduler_type_check,
    ADD CONSTRAINT scheduled_task_schedule_scheduler_type_check
        CHECK (scheduler_type IN ('SPRING', 'ELASTIC_JOB', 'MANUAL'));

ALTER TABLE scheduled_task_trigger_record
    DROP CONSTRAINT scheduled_task_trigger_scheduler_type_check,
    ADD CONSTRAINT scheduled_task_trigger_scheduler_type_check
        CHECK (scheduler_type IN ('SPRING', 'ELASTIC_JOB', 'MANUAL'));
