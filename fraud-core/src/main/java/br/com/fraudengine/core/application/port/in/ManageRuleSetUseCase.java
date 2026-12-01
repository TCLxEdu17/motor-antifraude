package br.com.fraudengine.core.application.port.in;

import br.com.fraudengine.core.application.model.RuleSetSnapshot;
import br.com.fraudengine.core.application.model.RuleSetUpdateResult;
import br.com.fraudengine.core.domain.rule.RuleMode;
import br.com.fraudengine.core.domain.rule.RuleSet;

/**
 * Porta de entrada: administração das regras em tempo de execução, sem redeploy.
 *
 * <p>Publicar não altera o estado local. A versão nova viaja pelo canal de distribuição e volta
 * por {@link #applyPublished}, o mesmo caminho em todas as instâncias.
 */
public interface ManageRuleSetUseCase {

    /** Conjunto em uso nesta instância, com o JSON de origem. */
    RuleSetSnapshot current();

    /** @throws br.com.fraudengine.core.application.exception.InvalidRuleSetException se for inválido */
    RuleSet validate(String json);

    /**
     * Valida e distribui um conjunto novo.
     *
     * @throws br.com.fraudengine.core.application.exception.InvalidRuleSetException      se for inválido
     * @throws br.com.fraudengine.core.application.exception.StaleRuleSetVersionException se a versão não for maior
     */
    RuleSet publish(String json);

    /**
     * Kill switch: muda só o modo de uma regra e distribui a versão seguinte.
     *
     * @return a versão publicada
     * @throws br.com.fraudengine.core.application.exception.RuleNotFoundException se a regra não existir
     */
    long changeMode(String ruleId, RuleMode mode);

    /** Aplica uma versão recebida do canal de distribuição; ignora versões que não são maiores. */
    RuleSetUpdateResult applyPublished(String json);
}
