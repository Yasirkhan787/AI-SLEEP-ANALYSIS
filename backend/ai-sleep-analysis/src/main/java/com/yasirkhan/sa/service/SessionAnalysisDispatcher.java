package com.yasirkhan.sa.service;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * Guarantees {@link SessionAnalysisHook#onDrainComplete(Long)} fires at most once
 * per analysis request. Callers invoke it only after any surrounding database
 * transaction has completed and its resources are released.
 */
@Service
public class SessionAnalysisDispatcher {

    private final SessionAnalysisHook analysisHook;
    private final Set<Long> triggeredSessionIds = ConcurrentHashMap.newKeySet();

    public SessionAnalysisDispatcher(SessionAnalysisHook analysisHook) {
        this.analysisHook = analysisHook;
    }

    public boolean dispatchOnce(Long sessionId) {
        if (!triggeredSessionIds.add(sessionId)) {
            return false;
        }
        try {
            analysisHook.onDrainComplete(sessionId);
            return true;
        } catch (RuntimeException ex) {
            triggeredSessionIds.remove(sessionId);
            throw ex;
        }
    }

    public boolean wasTriggered(Long sessionId) {
        return triggeredSessionIds.contains(sessionId);
    }

    public void reset(Long sessionId) {
        triggeredSessionIds.remove(sessionId);
    }
}
