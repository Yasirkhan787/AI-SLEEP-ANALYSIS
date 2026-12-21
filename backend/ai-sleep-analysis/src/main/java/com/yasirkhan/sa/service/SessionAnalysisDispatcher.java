package com.yasirkhan.sa.service;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Guarantees {@link SessionAnalysisHook#onDrainComplete(Long)} fires at most once
 * per {@code ANALYZING} session and always outside any active database transaction
 * (via {@code afterCommit} when called within a transaction).
 */
@Service
public class SessionAnalysisDispatcher {

    private final SessionAnalysisHook analysisHook;
    private final Set<Long> triggeredSessionIds = ConcurrentHashMap.newKeySet();

    public SessionAnalysisDispatcher(SessionAnalysisHook analysisHook) {
        this.analysisHook = analysisHook;
    }

    public boolean scheduleOnceAfterCommit(Long sessionId) {
        if (!triggeredSessionIds.add(sessionId)) {
            return false;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    analysisHook.onDrainComplete(sessionId);
                }

                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        triggeredSessionIds.remove(sessionId);
                    }
                }
            });
        } else {
            analysisHook.onDrainComplete(sessionId);
        }
        return true;
    }

    public boolean wasTriggered(Long sessionId) {
        return triggeredSessionIds.contains(sessionId);
    }

    public void reset(Long sessionId) {
        triggeredSessionIds.remove(sessionId);
    }
}
