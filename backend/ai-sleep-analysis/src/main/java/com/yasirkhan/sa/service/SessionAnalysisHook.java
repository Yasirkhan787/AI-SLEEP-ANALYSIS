package com.yasirkhan.sa.service;

/**
 * Boundary hook invoked once (outside any database transaction) when an
 * {@code ANALYZING} session receives its analysis trigger: both stop
 * acknowledgements, the stop-drain timeout, or an explicit reanalyze request.
 */
public interface SessionAnalysisHook {

    void onDrainComplete(Long sessionId);
}
