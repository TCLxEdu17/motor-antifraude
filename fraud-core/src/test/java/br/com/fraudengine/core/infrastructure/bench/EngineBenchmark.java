package br.com.fraudengine.core.infrastructure.bench;

import br.com.fraudengine.core.application.service.DetectTransactionService;
import br.com.fraudengine.core.application.service.RuleSetRegistry;
import br.com.fraudengine.core.domain.rule.RuleEngine;
import br.com.fraudengine.core.domain.rule.RuleSet;
import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Transaction;
import br.com.fraudengine.core.infrastructure.concurrent.KeyOrderedBatchExecutor;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetParser;
import br.com.fraudengine.core.infrastructure.memory.InMemoryFeatureStore;
import br.com.fraudengine.core.infrastructure.memory.InMemoryStores;
import br.com.fraudengine.core.infrastructure.memory.NoOpDecisionLog;
import br.com.fraudengine.core.infrastructure.memory.NoOpDetectionMetrics;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Mede o custo do núcleo (avaliação de regras + caso de uso com stores em memória).
 *
 * <p>Não mede rede, Kafka nem Redis. Serve para mostrar que a lógica de decisão não é o gargalo:
 * o orçamento de 500 ms é gasto quase todo em I/O. Rodar com:
 * {@code mvn -pl fraud-core test-compile exec:java -Dexec.mainClass=... -Dexec.classpathScope=test}
 * ou direto pela IDE.
 */
public final class EngineBenchmark {

    public static void main(String[] args) throws Exception {
        int events = args.length > 0 ? Integer.parseInt(args[0]) : 500_000;
        int accounts = 50_000;
        String json;
        try (InputStream in = EngineBenchmark.class.getResourceAsStream("/rules/default-ruleset.json")) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        ZoneId zone = ZoneId.of("America/Sao_Paulo");
        RuleSet rules = new JacksonRuleSetParser().parse(json);
        RuleEngine engine = new RuleEngine(zone);
        List<Transaction> txs = generate(events, accounts);

        // 1) só o motor de regras, num thread
        InMemoryFeatureStore warmStore = new InMemoryFeatureStore();
        List<Features> feats = new ArrayList<>(events);
        for (Transaction tx : txs) {
            feats.add(warmStore.enrich(tx));
        }
        for (int w = 0; w < 3; w++) {
            for (int i = 0; i < events; i++) {
                engine.evaluate(rules, txs.get(i), feats.get(i));
            }
        }
        long[] nanos = new long[events];
        long start = System.nanoTime();
        for (int i = 0; i < events; i++) {
            long t0 = System.nanoTime();
            engine.evaluate(rules, txs.get(i), feats.get(i));
            nanos[i] = System.nanoTime() - t0;
        }
        double secs = (System.nanoTime() - start) / 1e9;
        Arrays.sort(nanos);
        System.out.printf("Motor de regras (1 thread): %,.0f avaliações/s | p50=%.1f µs p99=%.1f µs p99.9=%.1f µs%n",
                events / secs, nanos[events / 2] / 1e3, nanos[(int) (events * 0.99)] / 1e3,
                nanos[(int) (events * 0.999)] / 1e3);

        // 2) caso de uso completo, em lotes de 500 com paralelismo por conta
        InMemoryFeatureStore store = new InMemoryFeatureStore();
        InMemoryStores.RecordingAlertPublisher alerts = new InMemoryStores.RecordingAlertPublisher();
        DetectTransactionService service = new DetectTransactionService(new InMemoryStores.Idempotency(), store,
                new RuleSetRegistry(new JacksonRuleSetParser(), json, Clock.systemUTC()), engine, alerts, NoOpDecisionLog.INSTANCE, NoOpDetectionMetrics.INSTANCE, Clock.systemUTC());
        List<Transaction> fresh = generate(events, accounts);
        start = System.nanoTime();
        try (KeyOrderedBatchExecutor executor = new KeyOrderedBatchExecutor(256)) {
            for (int i = 0; i < events; i += 500) {
                List<Transaction> batch = fresh.subList(i, Math.min(events, i + 500));
                executor.run(batch, Transaction::accountId, tx -> service.process(tx, Instant.now()));
            }
        }
        secs = (System.nanoTime() - start) / 1e9;
        System.out.printf("Caso de uso completo (lotes de 500, %d núcleos): %,.0f eventos/s | alertas=%,d (%.2f%%)%n",
                Runtime.getRuntime().availableProcessors(), events / secs, alerts.published().size(),
                100.0 * alerts.published().size() / events);
    }

    private static List<Transaction> generate(int n, int accounts) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Instant base = Instant.parse("2026-11-30T17:00:00Z");
        Channel[] channels = Channel.values();
        List<Transaction> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int accNum = r.nextInt(accounts);
            String acc = "acc-" + accNum;
            boolean geo = r.nextBoolean();
            // cada conta compra perto de "casa", com variação de ~1 km
            double homeLat = -23.5 + (accNum % 100) / 100.0;
            double homeLon = -46.6 + (accNum % 97) / 100.0;
            list.add(new Transaction("evt-" + i + "-" + r.nextLong(), "trx-" + i, acc, "tok-" + acc,
                    r.nextInt(100) < 97 ? r.nextLong(500, 30_000) : r.nextLong(30_000, 800_000),
                    "BRL", "m-" + r.nextInt(5000), "5411",
                    channels[r.nextInt(channels.length)], r.nextInt(1000) < 995 ? "BR" : "PT",
                    geo ? homeLat + r.nextDouble(-0.01, 0.01) : null,
                    geo ? homeLon + r.nextDouble(-0.01, 0.01) : null,
                    r.nextBoolean() ? "dev-" + r.nextInt(3) : null, base.plusMillis(i * 2L)));
        }
        return list;
    }
}
