package br.com.fraudengine.core.infrastructure.memory;

import br.com.fraudengine.core.application.model.CustomerNotification;
import br.com.fraudengine.core.application.port.out.AlertPublisher;
import br.com.fraudengine.core.application.port.out.IdempotencyStore;
import br.com.fraudengine.core.application.port.out.NotificationGateway;
import br.com.fraudengine.core.application.port.out.NotificationLog;
import br.com.fraudengine.core.domain.alert.Alert;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Adaptadores em memória para testes e benchmark. */
public final class InMemoryStores {

    private InMemoryStores() {
    }

    public static final class Idempotency implements IdempotencyStore {
        private final Set<String> processed = ConcurrentHashMap.newKeySet();
        private volatile boolean available = true;

        public void setAvailable(boolean available) {
            this.available = available;
        }

        @Override
        public boolean alreadyProcessed(String eventId) {
            check();
            return processed.contains(eventId);
        }

        @Override
        public void markProcessed(String eventId) {
            check();
            processed.add(eventId);
        }

        private void check() {
            if (!available) {
                throw new IllegalStateException("idempotency store indisponível (simulado)");
            }
        }
    }

    /** Guarda os alertas publicados. Pode simular falhas nas primeiras N publicações. */
    public static final class RecordingAlertPublisher implements AlertPublisher {
        private final List<Alert> published = new CopyOnWriteArrayList<>();
        private final AtomicInteger failuresLeft = new AtomicInteger();

        public void failNext(int times) {
            failuresLeft.set(times);
        }

        public List<Alert> published() {
            return published;
        }

        @Override
        public void publish(Alert alert) {
            if (failuresLeft.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new IllegalStateException("broker indisponível (simulado)");
            }
            published.add(alert);
        }
    }

    public static final class NotificationLogImpl implements NotificationLog {
        private final Set<String> sent = ConcurrentHashMap.newKeySet();
        private final Set<String> cooldown = ConcurrentHashMap.newKeySet();

        @Override
        public boolean alreadySent(String idempotencyKey) {
            return sent.contains(idempotencyKey);
        }

        @Override
        public void markSent(String idempotencyKey) {
            sent.add(idempotencyKey);
        }

        @Override
        public boolean inCooldown(String accountId) {
            return cooldown.contains(accountId);
        }

        @Override
        public void startCooldown(String accountId) {
            cooldown.add(accountId);
        }
    }

    public static final class RecordingGateway implements NotificationGateway {
        private final List<CustomerNotification> sent = new CopyOnWriteArrayList<>();
        private volatile boolean down;

        public void setDown(boolean down) {
            this.down = down;
        }

        public List<CustomerNotification> sent() {
            return sent;
        }

        @Override
        public void send(CustomerNotification notification) {
            if (down) {
                throw new IllegalStateException("provedor de push indisponível (simulado)");
            }
            sent.add(notification);
        }
    }
}
