package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.application.model.RuleSetSnapshot;
import br.com.fraudengine.core.application.model.RuleSetUpdateResult;
import br.com.fraudengine.core.application.port.out.RuleSetParser;
import br.com.fraudengine.core.application.port.out.RuleSetProvider;
import br.com.fraudengine.core.domain.rule.RuleSet;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Guarda o conjunto de regras em uso e permite trocá-lo em tempo de execução, sem redeploy.
 *
 * <p>A troca é atômica: cada evento é avaliado inteiro com uma versão só, nunca com metade de uma
 * versão e metade de outra. Versões iguais ou menores que a atual são ignoradas, o que torna a
 * atualização idempotente e segura contra mensagens fora de ordem.
 */
public final class RuleSetRegistry implements RuleSetProvider {

    private final RuleSetParser parser;
    private final Clock clock;
    private final AtomicReference<RuleSetSnapshot> current = new AtomicReference<>();

    public RuleSetRegistry(RuleSetParser parser, String initialDocument, Clock clock) {
        this.parser = parser;
        this.clock = clock;
        current.set(new RuleSetSnapshot(parser.parse(initialDocument), initialDocument, clock.instant()));
    }

    @Override
    public RuleSet current() {
        return current.get().ruleSet();
    }

    public RuleSetSnapshot snapshot() {
        return current.get();
    }

    /** Valida sem aplicar. */
    public RuleSet validate(String document) {
        return parser.parse(document);
    }

    /** Valida e aplica, se a versão for maior que a atual. */
    public RuleSetUpdateResult update(String document) {
        RuleSet candidate = parser.parse(document);
        RuleSetSnapshot next = new RuleSetSnapshot(candidate, document, clock.instant());
        while (true) {
            RuleSetSnapshot now = current.get();
            if (candidate.version() <= now.ruleSet().version()) {
                return RuleSetUpdateResult.IGNORED_NOT_NEWER;
            }
            if (current.compareAndSet(now, next)) {
                return RuleSetUpdateResult.APPLIED;
            }
        }
    }
}
