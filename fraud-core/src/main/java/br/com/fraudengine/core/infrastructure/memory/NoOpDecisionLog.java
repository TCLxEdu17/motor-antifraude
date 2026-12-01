package br.com.fraudengine.core.infrastructure.memory;

import br.com.fraudengine.core.application.port.out.DecisionLog;
import br.com.fraudengine.core.domain.rule.Evaluation;

import java.time.Instant;

/** Adaptador que descarta as decisões. Para testes e benchmark. */
public final class NoOpDecisionLog implements DecisionLog {

    public static final NoOpDecisionLog INSTANCE = new NoOpDecisionLog();

    private NoOpDecisionLog() {
    }

    @Override
    public void record(Evaluation evaluation, Instant receivedAt) {
        // intencionalmente vazio
    }
}
