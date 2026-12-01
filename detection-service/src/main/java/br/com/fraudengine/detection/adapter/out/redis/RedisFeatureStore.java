package br.com.fraudengine.detection.adapter.out.redis;

import br.com.fraudengine.core.application.port.out.FeatureStore;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.TimeWindow;
import br.com.fraudengine.core.domain.transaction.Transaction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisNoScriptException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Contexto do cliente no Redis, calculado por um script Lua numa única ida ao servidor.
 *
 * <p>O circuit breaker existe para proteger a latência: se o Redis começar a falhar, depois de
 * algumas falhas o circuito abre e as chamadas seguintes falham na hora, sem esperar o timeout.
 * O caso de uso trata a falha como modo degradado. A cada 5 s o circuito deixa passar uma
 * tentativa para ver se o Redis voltou.
 */
@ApplicationScoped
public class RedisFeatureStore implements FeatureStore {

    private static final TimeWindow[] WINDOWS = TimeWindow.values();
    private static final String WINDOWS_ARG = Arrays.stream(WINDOWS)
            .map(w -> String.valueOf(w.duration().toMillis()))
            .collect(Collectors.joining(","));

    @Inject
    JedisPooled jedis;

    @Inject
    ObjectMapper json;

    @ConfigProperty(name = "fraud.features.snapshot-ttl-seconds")
    long snapshotTtl;

    @ConfigProperty(name = "fraud.features.device-ttl-seconds")
    long deviceTtl;

    private String script;
    private volatile String sha;

    @PostConstruct
    void init() {
        try (InputStream in = getClass().getResourceAsStream("/lua/enrich.lua")) {
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    @CircuitBreaker(requestVolumeThreshold = 50, failureRatio = 0.5, delay = 5000, successThreshold = 3)
    public Features enrich(Transaction tx) {
        String tag = "{a:" + tx.accountId() + "}";
        List<String> keys = List.of(
                tag + ":snap:" + tx.eventId(),
                tag + ":tx",
                tag + ":loc",
                tag + ":dev",
                tag + ":profile");
        List<String> args = List.of(
                tx.eventId(),
                String.valueOf(tx.occurredAt().toEpochMilli()),
                String.valueOf(tx.amountCents()),
                tx.hasLocation() ? String.valueOf(tx.latitude()) : "",
                tx.hasLocation() ? String.valueOf(tx.longitude()) : "",
                tx.hasDevice() ? tx.deviceId() : "",
                WINDOWS_ARG,
                String.valueOf(snapshotTtl),
                String.valueOf(TimeWindow.longest().toMillis()),
                String.valueOf(deviceTtl));
        return parse(json, (String) eval(keys, args));
    }

    private Object eval(List<String> keys, List<String> args) {
        if (sha == null) {
            sha = jedis.scriptLoad(script);
        }
        try {
            return jedis.evalsha(sha, keys, args);
        } catch (JedisNoScriptException e) {
            // Redis reiniciou ou houve failover: o cache de scripts foi perdido.
            sha = jedis.scriptLoad(script);
            return jedis.evalsha(sha, keys, args);
        }
    }

    /** Contrato entre o JSON devolvido pelo Lua e o domínio. Coberto por RedisFeatureStoreParseTest. */
    static Features parse(ObjectMapper json, String raw) {
        try {
            JsonNode n = json.readTree(raw);
            Map<TimeWindow, Long> counts = new EnumMap<>(TimeWindow.class);
            Map<TimeWindow, Long> sums = new EnumMap<>(TimeWindow.class);
            for (int i = 0; i < WINDOWS.length; i++) {
                counts.put(WINDOWS[i], n.path("counts").path(i).asLong());
                sums.put(WINDOWS[i], n.path("sums").path(i).asLong());
            }
            Features.PreviousLocation previous = n.hasNonNull("prevLat")
                    ? new Features.PreviousLocation(n.get("prevLat").asDouble(), n.get("prevLon").asDouble(),
                    Instant.ofEpochMilli(n.get("prevTs").asLong()))
                    : null;
            int known = n.path("deviceKnown").asInt(-1);
            Boolean deviceKnown = known < 0 ? null : known == 1;
            Features.CustomerProfile profile = n.hasNonNull("avgTicketCents")
                    ? new Features.CustomerProfile(n.get("avgTicketCents").asLong(),
                    n.hasNonNull("homeCountry") ? n.get("homeCountry").asText() : null)
                    : null;
            return new Features(counts, sums, previous, deviceKnown, profile, true);
        } catch (IOException e) {
            throw new UncheckedIOException("Retrato de features ilegível", e);
        }
    }
}
