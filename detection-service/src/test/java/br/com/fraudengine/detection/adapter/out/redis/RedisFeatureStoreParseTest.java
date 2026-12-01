package br.com.fraudengine.detection.adapter.out.redis;

import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.TimeWindow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contrato entre o script Lua e o Java. As entradas são saídas reais do enrich.lua rodando num
 * Redis 7 (ver docs/TESTES.md).
 */
class RedisFeatureStoreParseTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void primeiraTransacaoDaConta() {
        Features f = RedisFeatureStore.parse(json,
                "{\"avgTicketCents\":20000,\"homeCountry\":\"BR\",\"sums\":[8000,8000,8000],"
                        + "\"counts\":[1,1,1],\"deviceKnown\":0}");

        assertTrue(f.available());
        assertEquals(1L, f.txCountByWindow().get(TimeWindow.ONE_MINUTE).longValue());
        assertFalse(f.deviceKnown());
        assertNull(f.previousLocation());
        assertEquals(20000L, f.profile().avgTicketCents());
    }

    @Test
    void transacaoComLocalizacaoAnterior() {
        Features f = RedisFeatureStore.parse(json,
                "{\"homeCountry\":\"BR\",\"avgTicketCents\":20000,\"prevTs\":1795000000000,\"prevLat\":-23.55,"
                        + "\"prevLon\":-46.63,\"sums\":[45000,45000,53000],\"counts\":[1,1,2],\"deviceKnown\":1}");

        assertEquals(-23.55, f.previousLocation().latitude());
        assertEquals(Instant.ofEpochMilli(1795000000000L), f.previousLocation().at());
        assertEquals(2L, f.txCountByWindow().get(TimeWindow.ONE_HOUR).longValue());
        assertEquals(53000L, f.amountSumByWindow().get(TimeWindow.ONE_HOUR).longValue());
        assertTrue(f.deviceKnown());
    }

    @Test
    void transacaoSemDispositivoESemPerfil() {
        Features f = RedisFeatureStore.parse(json, "{\"sums\":[1000,1000,1000],\"counts\":[7,7,8],\"deviceKnown\":-1}");

        assertNull(f.deviceKnown());
        assertNull(f.profile());
        assertEquals(7L, f.txCountByWindow().get(TimeWindow.ONE_MINUTE).longValue());
    }
}
