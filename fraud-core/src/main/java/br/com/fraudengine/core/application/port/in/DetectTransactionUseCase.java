package br.com.fraudengine.core.application.port.in;

import br.com.fraudengine.core.application.model.DetectionResult;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.time.Instant;

/** Porta de entrada: processar um evento de transação e decidir se gera alerta. */
public interface DetectTransactionUseCase {

    /**
     * @param receivedAt quando o evento entrou na plataforma; é a referência do SLO de 500 ms
     */
    DetectionResult process(Transaction transaction, Instant receivedAt);
}
