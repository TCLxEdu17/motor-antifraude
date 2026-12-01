package br.com.fraudengine.core.infrastructure.concurrent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Processa um lote em paralelo, mas mantém a ordem dentro de cada chave.
 *
 * <p>É o que permite atingir milhares de eventos por segundo sem quebrar as regras com estado:
 * duas transações da mesma conta são processadas uma depois da outra, na ordem em que chegaram
 * na partição; transações de contas diferentes rodam ao mesmo tempo, em virtual threads.
 *
 * <p>A concorrência é limitada por um semáforo, para não abrir mais chamadas simultâneas ao Redis
 * do que o pool de conexões aguenta (bulkhead).
 */
public final class KeyOrderedBatchExecutor implements AutoCloseable {

    public record Failure<T>(T item, Exception error) {
    }

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore permits;

    public KeyOrderedBatchExecutor(int maxConcurrentKeys) {
        if (maxConcurrentKeys < 1) {
            throw new IllegalArgumentException("maxConcurrentKeys deve ser >= 1");
        }
        this.permits = new Semaphore(maxConcurrentKeys);
    }

    /**
     * Executa o lote e só retorna quando todos os itens terminaram.
     *
     * @return os itens que falharam; os demais foram processados com sucesso
     */
    public <T> List<Failure<T>> run(List<T> items, Function<T, String> keyOf, Consumer<T> handler)
            throws InterruptedException {
        Map<String, List<T>> byKey = new LinkedHashMap<>();
        for (T item : items) {
            byKey.computeIfAbsent(keyOf.apply(item), k -> new ArrayList<>()).add(item);
        }

        List<Future<List<Failure<T>>>> futures = new ArrayList<>(byKey.size());
        for (List<T> group : byKey.values()) {
            permits.acquire();
            futures.add(executor.submit(() -> {
                try {
                    List<Failure<T>> failures = new ArrayList<>();
                    for (T item : group) {
                        try {
                            handler.accept(item);
                        } catch (Exception e) {
                            failures.add(new Failure<>(item, e));
                        }
                    }
                    return failures;
                } finally {
                    permits.release();
                }
            }));
        }

        List<Failure<T>> all = new ArrayList<>();
        for (Future<List<Failure<T>>> f : futures) {
            try {
                all.addAll(f.get());
            } catch (ExecutionException e) {
                throw new IllegalStateException("Falha inesperada no executor", e.getCause());
            }
        }
        return all;
    }

    @Override
    public void close() {
        executor.shutdown();
    }
}
