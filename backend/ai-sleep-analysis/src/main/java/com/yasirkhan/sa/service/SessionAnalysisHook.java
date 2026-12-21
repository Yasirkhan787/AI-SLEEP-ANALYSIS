package com.yasirkhan.sa.service;

/**
 * Boundary hook invoked once (outside any database transaction) when an
 * {@code ANALYZING} session finishes its stop drain window (both units acked
 * {@code STOP}, or the 60-second drain timeout elapsed after {@code ended_at}).
 *
 * <p>Step 4 registers {@link NoOpSessionAnalysisHook}. Step 5 will replace it
 * with the FastAPI ML analysis runner.
 */
public interface SessionAnalysisHook {

    void onDrainComplete(Long sessionId);
}
