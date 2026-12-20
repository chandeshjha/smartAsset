package com.aemtoolkit.core.schedule;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/** Fires once a minute on a single instance of the cluster and hands due schedules to the job queue. */
@Component(service = Runnable.class, property = {
        "scheduler.expression=0 * * * * ?",
        "scheduler.concurrent:Boolean=false",
        "scheduler.runOn=SINGLE"
})
public class ScheduleTicker implements Runnable {

    @Reference
    private ScheduleService schedules;

    @Override
    public void run() {
        schedules.triggerDue(LocalDateTime.now(ZoneOffset.UTC));
    }
}
