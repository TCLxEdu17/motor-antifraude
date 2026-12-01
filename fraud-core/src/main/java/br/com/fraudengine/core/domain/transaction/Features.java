package br.com.fraudengine.core.domain.transaction;

import java.time.Instant;
import java.util.Map;

/**
 * Contexto do cliente no momento da transação, calculado pelo {@code FeatureStore}.
 *
 * <p>É um retrato ("snapshot") tirado uma única vez por evento. Se o mesmo evento chegar de novo,
 * o store devolve o mesmo retrato, e a avaliação dá exatamente o mesmo resultado.
 *
 * @param txCountByWindow    quantidade de transações na janela, incluindo a atual
 * @param amountSumByWindow  soma dos valores na janela, incluindo a atual, em centavos
 * @param previousLocation   última localização conhecida antes desta transação; pode ser nula
 * @param deviceKnown        se o dispositivo já foi visto; nulo quando a transação não tem dispositivo
 * @param profile            perfil do cliente; pode ser nulo se ainda não houver histórico
 * @param available          falso quando o store estava indisponível e o motor avaliou em modo degradado
 */
public record Features(
        Map<TimeWindow, Long> txCountByWindow,
        Map<TimeWindow, Long> amountSumByWindow,
        PreviousLocation previousLocation,
        Boolean deviceKnown,
        CustomerProfile profile,
        boolean available) {

    private static final Features UNAVAILABLE = new Features(Map.of(), Map.of(), null, null, null, false);

    public Features {
        txCountByWindow = Map.copyOf(txCountByWindow);
        amountSumByWindow = Map.copyOf(amountSumByWindow);
    }

    /** Usado quando o store de estado não responde: as regras com estado ficam "indeterminadas". */
    public static Features unavailable() {
        return UNAVAILABLE;
    }

    public record PreviousLocation(double latitude, double longitude, Instant at) {
    }

    /**
     * @param avgTicketCents ticket médio do cliente, em centavos
     * @param homeCountry    país de residência (ISO-3166 alfa-2)
     */
    public record CustomerProfile(long avgTicketCents, String homeCountry) {
    }
}
