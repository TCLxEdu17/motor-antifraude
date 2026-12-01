package br.com.fraudengine.core;

import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.TimeWindow;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** Fábrica de dados de teste. Horários em America/Sao_Paulo. */
public final class TestData {

    public static final ZoneId SP = ZoneId.of("America/Sao_Paulo");
    /** 14h em São Paulo, horário comercial. */
    public static final Instant AFTERNOON = Instant.parse("2026-11-30T17:00:00Z");
    /** 3h em São Paulo, madrugada. */
    public static final Instant NIGHT = Instant.parse("2026-11-30T06:00:00Z");

    public static final double SAO_PAULO_LAT = -23.5505;
    public static final double SAO_PAULO_LON = -46.6333;
    public static final double LISBOA_LAT = 38.7223;
    public static final double LISBOA_LON = -9.1393;

    private TestData() {
    }

    public static Builder tx() {
        return new Builder();
    }

    public static String defaultRules() {
        try (InputStream in = TestData.class.getResourceAsStream("/rules/default-ruleset.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Features features(long countLastMinute, Features.CustomerProfile profile) {
        Map<TimeWindow, Long> counts = new EnumMap<>(TimeWindow.class);
        Map<TimeWindow, Long> sums = new EnumMap<>(TimeWindow.class);
        for (TimeWindow w : TimeWindow.values()) {
            counts.put(w, countLastMinute);
            sums.put(w, 0L);
        }
        return new Features(counts, sums, null, true, profile, true);
    }

    public static final class Builder {
        private String eventId = UUID.randomUUID().toString();
        private String accountId = "acc-1";
        private long amountCents = 10_000;
        private Channel channel = Channel.POS;
        private String country = "BR";
        private Double lat;
        private Double lon;
        private String deviceId;
        private Instant at = AFTERNOON;

        public Builder eventId(String v) { this.eventId = v; return this; }
        public Builder account(String v) { this.accountId = v; return this; }
        public Builder amount(long cents) { this.amountCents = cents; return this; }
        public Builder channel(Channel v) { this.channel = v; return this; }
        public Builder country(String v) { this.country = v; return this; }
        public Builder at(Instant v) { this.at = v; return this; }
        public Builder device(String v) { this.deviceId = v; return this; }
        public Builder location(double latitude, double longitude) {
            this.lat = latitude;
            this.lon = longitude;
            return this;
        }

        public Transaction build() {
            return new Transaction(eventId, "trx-" + eventId, accountId, "tok-" + accountId,
                    amountCents, "BRL", "loja-123", "5411", channel, country, lat, lon, deviceId, at);
        }
    }
}
