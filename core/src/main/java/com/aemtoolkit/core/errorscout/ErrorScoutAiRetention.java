package com.aemtoolkit.core.errorscout;

import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/** Expires persisted AI analysis data and marks abandoned jobs as failed. */
@Component(service = Runnable.class, property = {
        "scheduler.expression=0 0 * * * ?",
        "scheduler.concurrent:Boolean=false",
        "scheduler.runOn=SINGLE"
})
public class ErrorScoutAiRetention implements Runnable {

    @Reference
    private ErrorScoutAiService service;

    @Override
    public void run() {
        service.cleanupExpired();
    }
}
