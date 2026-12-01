package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.application.exception.RuleNotFoundException;
import br.com.fraudengine.core.application.exception.StaleRuleSetVersionException;
import br.com.fraudengine.core.application.model.RuleSetSnapshot;
import br.com.fraudengine.core.application.model.RuleSetUpdateResult;
import br.com.fraudengine.core.application.port.in.ManageRuleSetUseCase;
import br.com.fraudengine.core.application.port.out.RuleSetDocumentEditor;
import br.com.fraudengine.core.application.port.out.RuleSetPublisher;
import br.com.fraudengine.core.domain.rule.RuleMode;
import br.com.fraudengine.core.domain.rule.RuleSet;

/**
 * Casos de uso de administração das regras. Contém as decisões que antes viviam no controller
 * REST: a versão precisa crescer, e o kill switch é "mesma regra, outro modo, versão seguinte".
 */
public final class RuleSetManagementService implements ManageRuleSetUseCase {

    private final RuleSetRegistry registry;
    private final RuleSetPublisher publisher;
    private final RuleSetDocumentEditor editor;

    public RuleSetManagementService(RuleSetRegistry registry, RuleSetPublisher publisher,
                                    RuleSetDocumentEditor editor) {
        this.registry = registry;
        this.publisher = publisher;
        this.editor = editor;
    }

    @Override
    public RuleSetSnapshot current() {
        return registry.snapshot();
    }

    @Override
    public RuleSet validate(String json) {
        return registry.validate(json);
    }

    @Override
    public RuleSet publish(String json) {
        RuleSet candidate = registry.validate(json);
        long current = registry.current().version();
        if (candidate.version() <= current) {
            throw new StaleRuleSetVersionException(candidate.version(), current);
        }
        publisher.publish(json);
        return candidate;
    }

    @Override
    public long changeMode(String ruleId, RuleMode mode) {
        long next = registry.current().version() + 1;
        String document = editor.withRuleMode(registry.snapshot().source(), ruleId, mode, next)
                .orElseThrow(() -> new RuleNotFoundException(ruleId));
        registry.validate(document); // nunca distribui um documento que as instâncias recusariam
        publisher.publish(document);
        return next;
    }

    @Override
    public RuleSetUpdateResult applyPublished(String json) {
        return registry.update(json);
    }
}
