package br.com.fraudengine.detection.infrastructure;

import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import redis.clients.jedis.ConnectionPoolConfig;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;

import java.time.Duration;

/**
 * Cliente Redis com pool. O timeout curto (50 ms) é proposital: o Redis está no caminho de cada
 * evento, e é melhor seguir em modo degradado do que estourar o SLO de 500 ms esperando por ele.
 */
public class JedisProducer {

    @Produces
    @Singleton
    JedisPooled jedis(@ConfigProperty(name = "fraud.redis.host") String host,
                      @ConfigProperty(name = "fraud.redis.port") int port,
                      @ConfigProperty(name = "fraud.redis.timeout-ms") int timeoutMs,
                      @ConfigProperty(name = "fraud.redis.pool-size") int poolSize) {
        ConnectionPoolConfig pool = new ConnectionPoolConfig();
        pool.setMaxTotal(poolSize);
        pool.setMaxIdle(poolSize);
        pool.setMinIdle(Math.min(16, poolSize));
        pool.setMaxWait(Duration.ofMillis(timeoutMs));
        DefaultJedisClientConfig client = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(timeoutMs)
                .socketTimeoutMillis(timeoutMs)
                .clientName("detection-service")
                .build();
        return new JedisPooled(new HostAndPort(host, port), client, pool);
    }

    void close(@Disposes JedisPooled jedis) {
        jedis.close();
    }
}
