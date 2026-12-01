package br.com.fraudengine.core.application.model;

import br.com.fraudengine.core.domain.alert.Alert;
import br.com.fraudengine.core.domain.rule.Evaluation;

import java.util.Optional;

/** Resultado do processamento de um evento. */
public record DetectionResult(Outcome outcome, Optional<Alert> alert, Optional<Evaluation> evaluation) {

    public static DetectionResult duplicate() {
        return new DetectionResult(Outcome.DUPLICATE, Optional.empty(), Optional.empty());
    }

    public static DetectionResult clean(Evaluation evaluation) {
        return new DetectionResult(Outcome.CLEAN, Optional.empty(), Optional.of(evaluation));
    }

    public static DetectionResult alerted(Evaluation evaluation, Alert alert) {
        return new DetectionResult(Outcome.ALERTED, Optional.of(alert), Optional.of(evaluation));
    }
}
