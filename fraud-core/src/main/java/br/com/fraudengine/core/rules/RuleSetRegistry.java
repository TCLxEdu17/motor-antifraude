package br.com.fraudengine.core.rules;

import br.com.fraudengine.core.application.port.RuleSetProvider;
import br.com.fraudengine.core.rules.dsl.RuleSetParser;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Guarda o conjunto de regras em uso e permite trocá-lo em tempo de execução, sem redeploy.
 *
 * <p>A troca é atômica: cada evento é avaliado inteiro com uma versão só, nunca com metade de uma
 * versão e metade de outra. Versões iguais ou menores que a atual são ignoradas, o que torna a
 * atualização idempotente e segura contra mensagens fora de ordem.
 */
public final class RuleSetRegistry implements RuleSetProvider {

    public record Loaded(RuleSet ruleSet, String source, Instant loadedAt) {
    }

    public enum UpdateResult { APPLIED, IGNORED_NOT_NEWER }

    private final RuleSetParser parser = new RuleSetParser();
    private final AtomicReference<Loaded> current = new AtomicReference<>();

    public RuleSetRegistry(String initialJson) {
        RuleSet initial = parser.parse(initialJson);
        current.set(new Loaded(initial, initialJson, Instant.now()));
    }

    @Override
    public RuleSet current() {
        return current.get().ruleSet();
    }

    public Loaded loaded() {
        return current.get();
    }

    /** Valida sem aplicar. Lança {@code InvalidRuleSetException} se o JSON for inválido. */
    public RuleSet validate(String json) {
        return parser.parse(json);
    }

    /** Valida e aplica, se a versão for maior que a atual. */
    public UpdateResult update(String json) {
        RuleSet candidate = parser.parse(json);
        Loaded next = new Loaded(candidate, json, Instant.now());
        while (true) {
            Loaded now = current.get();
            if (candidate.version() <= now.ruleSet().version()) {
                return UpdateResult.IGNORED_NOT_NEWER;
            }
            if (current.compareAndSet(now, next)) {
                return UpdateResult.APPLIED;
            }
        }
    }
}
