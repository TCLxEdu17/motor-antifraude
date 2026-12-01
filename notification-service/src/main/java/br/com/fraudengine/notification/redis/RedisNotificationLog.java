package br.com.fraudengine.notification.redis;

import br.com.fraudengine.core.application.port.NotificationLog;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import redis.clients.jedis.JedisPooled;

/** Notificações já enviadas, por chave de idempotência, com TTL de 7 dias. */
@ApplicationScoped
public class RedisNotificationLog implements NotificationLog {

    private static final String PREFIX = "notif:sent:";
    private static final String COOLDOWN = "notif:cooldown:";

    @ConfigProperty(name = "fraud.notification.cooldown-seconds")
    long cooldownSeconds;

    @ConfigProperty(name = "fraud.redis.host")
    String host;

    @ConfigProperty(name = "fraud.redis.port")
    int port;

    @ConfigProperty(name = "fraud.notification.dedup-ttl-seconds")
    long ttlSeconds;

    private volatile JedisPooled jedis;

    private JedisPooled jedis() {
        if (jedis == null) {
            synchronized (this) {
                if (jedis == null) {
                    jedis = new JedisPooled(host, port);
                }
            }
        }
        return jedis;
    }

    @Override
    public boolean alreadySent(String key) {
        return jedis().exists(PREFIX + key);
    }

    @Override
    public void markSent(String key) {
        jedis().setex(PREFIX + key, ttlSeconds, "1");
    }

    @Override
    public boolean inCooldown(String accountId) {
        return jedis().exists(COOLDOWN + accountId);
    }

    @Override
    public void startCooldown(String accountId) {
        jedis().setex(COOLDOWN + accountId, cooldownSeconds, "1");
    }

    @PreDestroy
    void close() {
        if (jedis != null) {
            jedis.close();
        }
    }
}
