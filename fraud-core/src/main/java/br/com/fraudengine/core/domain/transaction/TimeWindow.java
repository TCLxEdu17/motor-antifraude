package br.com.fraudengine.core.domain.transaction;

import java.time.Duration;
import java.util.Arrays;

/**
 * Janelas de tempo suportadas pelas regras com estado.
 *
 * <p>O conjunto é fechado de propósito: cada janela custa memória no Redis por conta,
 * então uma janela nova é decisão de capacidade, não só de regra.
 */
public enum TimeWindow {
    ONE_MINUTE("1m", Duration.ofMinutes(1)),
    TEN_MINUTES("10m", Duration.ofMinutes(10)),
    ONE_HOUR("1h", Duration.ofHours(1));

    private final String code;
    private final Duration duration;

    TimeWindow(String code, Duration duration) {
        this.code = code;
        this.duration = duration;
    }

    public String code() {
        return code;
    }

    public Duration duration() {
        return duration;
    }

    /** A maior janela define por quanto tempo o histórico de cada conta é guardado. */
    public static Duration longest() {
        return Arrays.stream(values()).map(TimeWindow::duration).max(Duration::compareTo).orElseThrow();
    }

    public static TimeWindow fromCode(String code) {
        for (TimeWindow w : values()) {
            if (w.code.equals(code)) {
                return w;
            }
        }
        throw new IllegalArgumentException("Janela desconhecida: " + code + ". Use 1m, 10m ou 1h");
    }
}
