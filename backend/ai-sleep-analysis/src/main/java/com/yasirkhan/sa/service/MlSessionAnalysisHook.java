package com.yasirkhan.sa.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

@Component
public class MlSessionAnalysisHook implements SessionAnalysisHook {

    private static final Logger log = LoggerFactory.getLogger(MlSessionAnalysisHook.class);

    private final SleepAnalysisRunner analysisRunner;
    private final TaskExecutor analysisTaskExecutor;

    public MlSessionAnalysisHook(
        SleepAnalysisRunner analysisRunner,
        @Qualifier("analysisTaskExecutor") TaskExecutor analysisTaskExecutor
    ) {
        this.analysisRunner = analysisRunner;
        this.analysisTaskExecutor = analysisTaskExecutor;
    }

    @Override
    public void onDrainComplete(Long sessionId) {
        try {
            analysisTaskExecutor.execute(() -> analysisRunner.analyzeSession(sessionId));
            log.info("Queued background analysis for session {}.", sessionId);
        } catch (TaskRejectedException ex) {
            log.error("Unable to queue background analysis for session {}.", sessionId, ex);
            throw ex;
        }
    }
}
