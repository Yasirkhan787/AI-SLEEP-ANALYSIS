package com.yasirkhan.sa.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class NoOpSessionAnalysisHook implements SessionAnalysisHook {

    private static final Logger log = LoggerFactory.getLogger(NoOpSessionAnalysisHook.class);

    @Override
    public void onDrainComplete(Long sessionId) {
        log.info("Stop drain window complete for session {} (ML execution deferred to Step 5).", sessionId);
    }
}
