package br.com.fraudengine.core.infrastructure.concurrent;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetryWithBackoffTest {

    @Test
    void repeteAteDarCerto() {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger retries = new AtomicInteger();

        new RetryWithBackoff(3, 1).run(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new IllegalStateException("falha passageira");
            }
        }, e -> retries.incrementAndGet());

        assertEquals(3, calls.get());
        assertEquals(2, retries.get());
    }

    @Test
    void esgotadasAsTentativasPropagaAUltimaFalha() {
        AtomicInteger calls = new AtomicInteger();

        assertThrows(IllegalStateException.class, () -> new RetryWithBackoff(2, 1).run(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("sempre falha");
        }, e -> { }));

        assertEquals(2, calls.get());
    }

    @Test
    void backoffCresceEOJitterNaoPassaDeMeiaBase() {
        RetryWithBackoff retry = new RetryWithBackoff(5, 100);

        for (int i = 0; i < 50; i++) {
            long first = retry.delayFor(1);
            long third = retry.delayFor(3);
            assertTrue(first >= 100 && first <= 150, "1ª espera: " + first);
            assertTrue(third >= 400 && third <= 600, "3ª espera: " + third);
        }
    }
}
