package br.com.fraudengine.core.infrastructure.memory;

import br.com.fraudengine.core.application.port.out.FeatureStore;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.TimeWindow;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Implementação em memória com a mesma semântica do script Lua do Redis.
 * Usada nos testes e no benchmark do motor. Não é para produção: não tem expiração nem limite.
 */
public final class InMemoryFeatureStore implements FeatureStore {

    private record Entry(Instant at, long amountCents) {
    }

    private static final class AccountState {
        final Deque<Entry> history = new ArrayDeque<>();
        Features.PreviousLocation lastLocation;
        final Set<String> devices = new HashSet<>();
    }

    private final Map<String, AccountState> accounts = new ConcurrentHashMap<>();
    private final Map<String, Features.CustomerProfile> profiles = new ConcurrentHashMap<>();
    private final Map<String, Features> snapshots = new ConcurrentHashMap<>();
    private volatile boolean available = true;

    public void putProfile(String accountId, Features.CustomerProfile profile) {
        profiles.put(accountId, profile);
    }

    /** Simula queda do store. */
    public void setAvailable(boolean available) {
        this.available = available;
    }

    @Override
    public Features enrich(Transaction tx) {
        if (!available) {
            throw new IllegalStateException("feature store indisponível (simulado)");
        }
        Features previous = snapshots.get(tx.eventId());
        if (previous != null) {
            return previous; // idempotente: mesmo evento, mesmo retrato
        }
        AccountState state = accounts.computeIfAbsent(tx.accountId(), k -> new AccountState());
        synchronized (state) {
            Features again = snapshots.get(tx.eventId());
            if (again != null) {
                return again;
            }
            Instant now = tx.occurredAt();
            Instant oldestKept = now.minus(TimeWindow.longest());
            while (!state.history.isEmpty() && state.history.peekFirst().at().isBefore(oldestKept)) {
                state.history.pollFirst();
            }
            state.history.addLast(new Entry(now, tx.amountCents()));

            Map<TimeWindow, Long> counts = new EnumMap<>(TimeWindow.class);
            Map<TimeWindow, Long> sums = new EnumMap<>(TimeWindow.class);
            for (TimeWindow w : TimeWindow.values()) {
                Instant from = now.minus(w.duration());
                long count = 0;
                long sum = 0;
                for (Entry e : state.history) {
                    if (!e.at().isBefore(from) && !e.at().isAfter(now)) {
                        count++;
                        sum += e.amountCents();
                    }
                }
                counts.put(w, count);
                sums.put(w, sum);
            }

            Features.PreviousLocation prevLocation = state.lastLocation;
            Boolean deviceKnown = tx.hasDevice() ? state.devices.contains(tx.deviceId()) : null;

            if (tx.hasLocation() && (prevLocation == null || !now.isBefore(prevLocation.at()))) {
                state.lastLocation = new Features.PreviousLocation(tx.latitude(), tx.longitude(), now);
            }
            if (tx.hasDevice()) {
                state.devices.add(tx.deviceId());
            }

            Features snapshot = new Features(counts, sums, prevLocation, deviceKnown,
                    profiles.get(tx.accountId()), true);
            snapshots.put(tx.eventId(), snapshot);
            return snapshot;
        }
    }
}
