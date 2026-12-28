package com.aemtoolkit.core.schedule;

import org.apache.sling.event.jobs.Job;
import org.apache.sling.event.jobs.consumer.JobConsumer;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/** Runs one scheduled archive / report. Failures are recorded on the schedule, not retried (runs are heavy). */
@Component(service = JobConsumer.class, property = {
        JobConsumer.PROPERTY_TOPICS + "=" + ScheduleService.TOPIC
})
public class ScheduleJobConsumer implements JobConsumer {

    @Reference
    private ScheduleService schedules;

    @Override
    public JobResult process(Job job) {
        String id = job.getProperty("scheduleId", String.class);
        return schedules.execute(id) ? JobResult.OK : JobResult.CANCEL;
    }
}
