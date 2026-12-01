package br.com.fraudengine.core.infrastructure.concurrent;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyOrderedBatchExecutorTest {

    record Item(String key, int seq) {
    }

    @Test
    void mantemAOrdemDentroDeCadaChave() throws Exception {
        List<Item> batch = new ArrayList<>();
        for (int seq = 0; seq < 200; seq++) {
            for (String key : List.of("a", "b", "c", "d")) {
                batch.add(new Item(key, seq));
            }
        }
        Map<String, List<Integer>> seen = new ConcurrentHashMap<>();

        try (KeyOrderedBatchExecutor executor = new KeyOrderedBatchExecutor(4)) {
            executor.run(batch, Item::key, item -> {
                seen.computeIfAbsent(item.key(), k -> new CopyOnWriteArrayList<>()).add(item.seq());
            });
        }

        for (List<Integer> order : seen.values()) {
            for (int i = 0; i < order.size(); i++) {
                assertEquals(i, order.get(i).intValue());
            }
        }
    }

    @Test
    void processaChavesDiferentesEmParalelo() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        List<Item> batch = new ArrayList<>();
        for (int k = 0; k < 8; k++) {
            batch.add(new Item("k" + k, 0));
        }

        try (KeyOrderedBatchExecutor executor = new KeyOrderedBatchExecutor(8)) {
            executor.run(batch, Item::key, item -> {
                peak.accumulateAndGet(running.incrementAndGet(), Math::max);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                running.decrementAndGet();
            });
        }

        assertTrue(peak.get() > 1, "esperava execução paralela, pico foi " + peak.get());
    }

    @Test
    void falhaDeUmItemNaoImpedeOsOutros() throws Exception {
        List<Item> batch = List.of(new Item("a", 0), new Item("a", 1), new Item("b", 0));
        List<Item> processed = new CopyOnWriteArrayList<>();

        List<KeyOrderedBatchExecutor.Failure<Item>> failures;
        try (KeyOrderedBatchExecutor executor = new KeyOrderedBatchExecutor(2)) {
            failures = executor.run(batch, Item::key, item -> {
                if (item.seq() == 0 && item.key().equals("a")) {
                    throw new IllegalStateException("boom");
                }
                processed.add(item);
            });
        }

        assertEquals(1, failures.size());
        assertEquals(2, processed.size());
    }
}
