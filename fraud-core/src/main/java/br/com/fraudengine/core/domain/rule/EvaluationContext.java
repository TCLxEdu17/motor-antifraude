package br.com.fraudengine.core.domain.rule;

import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Geo;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.time.Duration;
import java.time.ZoneId;

/**
 * O que uma condição pode enxergar: o evento, o contexto do cliente e o fuso usado para horários.
 */
public record EvaluationContext(Transaction transaction, Features features, ZoneId zone) {

    /** Abaixo disso, a diferença de tempo vira ruído de relógio, então usamos um piso. */
    private static final Duration MIN_TRAVEL_INTERVAL = Duration.ofMinutes(1);

    public int localHour() {
        return transaction.occurredAt().atZone(zone).getHour();
    }

    /**
     * Velocidade implícita entre a localização anterior e a atual, em km/h.
     *
     * @return {@code null} quando não dá para calcular (sem localização atual ou anterior)
     */
    public Double travelSpeedKmh() {
        Features.PreviousLocation previous = features.previousLocation();
        if (!transaction.hasLocation() || previous == null) {
            return null;
        }
        double km = Geo.distanceKm(previous.latitude(), previous.longitude(),
                transaction.latitude(), transaction.longitude());
        Duration elapsed = Duration.between(previous.at(), transaction.occurredAt()).abs();
        if (elapsed.compareTo(MIN_TRAVEL_INTERVAL) < 0) {
            elapsed = MIN_TRAVEL_INTERVAL;
        }
        double hours = elapsed.toMillis() / 3_600_000.0;
        return km / hours;
    }
}
