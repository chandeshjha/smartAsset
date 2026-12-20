package com.aemtoolkit.core.errorscout;

import org.apache.sling.event.jobs.Job;
import org.apache.sling.event.jobs.consumer.JobConsumer;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/** Processes one durable Error Scout AI analysis job. */
@Component(service = JobConsumer.class, property = {
        JobConsumer.PROPERTY_TOPICS + "=" + ErrorScoutAiService.TOPIC
})
public class ErrorScoutAiJobConsumer implements JobConsumer {

    @Reference
    private ErrorScoutAiService service;

    @Override
    public JobResult process(Job job) {
        service.process(job.getProperty("jobId", String.class));
        return JobResult.OK;
    }
}
