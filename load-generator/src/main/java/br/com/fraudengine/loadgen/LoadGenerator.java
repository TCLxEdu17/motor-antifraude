package br.com.fraudengine.loadgen;

import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.domain.transaction.Transaction;
import br.com.fraudengine.core.infrastructure.contract.TransactionMessage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.Pipeline;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Gera carga no tópico de transações, com uma fração de cenários suspeitos.
 *
 * <pre>
 * mvn -pl load-generator exec:java -Dexec.args="--tps 2000 --seconds 60 --accounts 100000 --fraud-pct 1"
 * </pre>
 *
 * Cenários suspeitos: rajada (8 compras em segundos), deslocamento impossível (São Paulo e Lisboa
 * em minutos), valor alto em país de risco e compra muito acima do ticket médio.
 */
public final class LoadGenerator {

    private static final double SP_LAT = -23.55;
    private static final double SP_LON = -46.63;
    private static final double LIS_LAT = 38.72;
    private static final double LIS_LON = -9.14;

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = parse(args);
        int tps = Integer.parseInt(opt.getOrDefault("tps", "1000"));
        int seconds = Integer.parseInt(opt.getOrDefault("seconds", "30"));
        int accounts = Integer.parseInt(opt.getOrDefault("accounts", "50000"));
        double fraudPct = Double.parseDouble(opt.getOrDefault("fraud-pct", "1"));
        String bootstrap = opt.getOrDefault("bootstrap", "localhost:9092");
        String redisHost = opt.getOrDefault("redis-host", "localhost");
        String topic = opt.getOrDefault("topic", "fraud.transactions.v1");

        seedProfiles(redisHost, accounts);

        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        Map<String, AtomicLong> sent = new HashMap<>();

        try (KafkaProducer<String, String> producer = new KafkaProducer<>(producerProps(bootstrap))) {
            for (int s = 0; s < seconds; s++) {
                long start = System.nanoTime();
                int emitted = 0;
                while (emitted < tps) {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    String account = "acc-" + r.nextInt(accounts);
                    String scenario = r.nextDouble(100) < fraudPct ? pickFraud(r) : "normal";
                    for (Transaction tx : scenario(scenario, account, r)) {
                        producer.send(new ProducerRecord<>(topic, tx.accountId(), json.writeValueAsString(TransactionMessage.from(tx))));
                        emitted++;
                    }
                    sent.computeIfAbsent(scenario, k -> new AtomicLong()).incrementAndGet();
                }
                long elapsedMs = (System.nanoTime() - start) / 1_000_000;
                if (elapsedMs < 1000) {
                    Thread.sleep(1000 - elapsedMs);
                }
                System.out.printf("t=%3ds  enviados=%d  (alvo %d tps)%n", s + 1, emitted, tps);
            }
            producer.flush();
        }
        System.out.println("Cenários gerados: " + sent);
    }

    private static String pickFraud(ThreadLocalRandom r) {
        return switch (r.nextInt(4)) {
            case 0 -> "rajada";
            case 1 -> "deslocamento-impossivel";
            case 2 -> "pais-de-risco";
            default -> "acima-do-perfil";
        };
    }

    private static Transaction[] scenario(String name, String account, ThreadLocalRandom r) {
        Instant now = Instant.now();
        int acc = Integer.parseInt(account.substring(4));
        double homeLat = SP_LAT + (acc % 100) / 200.0;
        double homeLon = SP_LON + (acc % 97) / 200.0;
        return switch (name) {
            case "rajada" -> {
                Transaction[] burst = new Transaction[8];
                for (int i = 0; i < burst.length; i++) {
                    burst[i] = tx(account, r.nextLong(1_000, 20_000), Channel.ECOMMERCE, "BR", null, null,
                            "dev-" + acc, now.plusMillis(i * 500L));
                }
                yield burst;
            }
            case "deslocamento-impossivel" -> new Transaction[]{
                    tx(account, 8_000, Channel.POS, "BR", SP_LAT, SP_LON, null, now.minusSeconds(20 * 60)),
                    tx(account, 45_000, Channel.POS, "PT", LIS_LAT, LIS_LON, null, now)
            };
            case "pais-de-risco" -> new Transaction[]{
                    tx(account, 750_000, Channel.ECOMMERCE, "XA", null, null, "dev-" + acc, now)
            };
            case "acima-do-perfil" -> new Transaction[]{
                    tx(account, 600_000, Channel.APP, "BR", homeLat, homeLon, "dev-novo-" + UUID.randomUUID(), now)
            };
            default -> {
                boolean geo = r.nextBoolean();
                yield new Transaction[]{
                        tx(account, r.nextLong(500, 25_000), Channel.values()[r.nextInt(Channel.values().length)],
                                "BR",
                                geo ? homeLat + r.nextDouble(-0.01, 0.01) : null,
                                geo ? homeLon + r.nextDouble(-0.01, 0.01) : null,
                                r.nextInt(10) < 7 ? "dev-" + acc : null, now)
                };
            }
        };
    }

    private static Transaction tx(String account, long cents, Channel channel, String country,
                                  Double lat, Double lon, String device, Instant at) {
        String id = UUID.randomUUID().toString();
        return new Transaction(id, "trx-" + id.substring(0, 8), account, "tok-" + account, cents, "BRL",
                "loja-" + ThreadLocalRandom.current().nextInt(5_000), "5411", channel, country, lat, lon, device, at);
    }

    /** Perfil de cliente no Redis (em produção viria por CDC da base de clientes). */
    private static void seedProfiles(String redisHost, int accounts) {
        try (JedisPooled jedis = new JedisPooled(redisHost, 6379)) {
            Pipeline p = jedis.pipelined();
            for (int i = 0; i < accounts; i++) {
                String key = "{a:acc-" + i + "}:profile";
                p.hset(key, Map.of("avgTicketCents", String.valueOf(8_000 + (i % 20) * 1_000), "homeCountry", "BR"));
                if (i % 5_000 == 0) {
                    p.sync();
                }
            }
            p.sync();
            System.out.printf("Perfis gravados para %d contas%n", accounts);
        }
    }

    private static Properties producerProps(String bootstrap) {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.ACKS_CONFIG, "1");
        p.put(ProducerConfig.LINGER_MS_CONFIG, "5");
        p.put(ProducerConfig.COMPRESSION_TYPE_CONFIG, "lz4");
        return p;
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            m.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        }
        return m;
    }
}
