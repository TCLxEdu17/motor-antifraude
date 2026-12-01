package br.com.fraudengine.core.infrastructure.concurrent;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Repete uma operação com backoff exponencial e jitter.
 *
 * <p>O jitter evita que muitas threads, depois de uma falha comum, tentem de novo no mesmo
 * instante (efeito manada) e derrubem a dependência que acabou de voltar.
 */
public final class RetryWithBackoff {

    private final int maxAttempts;
    private final long baseDelayMs;

    public RetryWithBackoff(int maxAttempts, long baseDelayMs) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts deve ser pelo menos 1");
        }
        this.maxAttempts = maxAttempts;
        this.baseDelayMs = baseDelayMs;
    }

    /**
     * @param onRetry chamado a cada falha que será repetida (métrica, log)
     * @throws RuntimeException a última falha, quando as tentativas se esgotam
     */
    public void run(Runnable action, Consumer<RuntimeException> onRetry) {
        int attempt = 0;
        while (true) {
            try {
                action.run();
                return;
            } catch (RuntimeException e) {
                attempt++;
                if (attempt >= maxAttempts) {
                    throw e;
                }
                onRetry.accept(e);
                sleep(delayFor(attempt));
            }
        }
    }

    long delayFor(int attempt) {
        long base = baseDelayMs * (1L << (attempt - 1));
        return base + ThreadLocalRandom.current().nextLong(base / 2 + 1);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrompido durante o backoff", e);
        }
    }
}
