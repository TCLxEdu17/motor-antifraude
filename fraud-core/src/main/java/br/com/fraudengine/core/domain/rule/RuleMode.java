package br.com.fraudengine.core.domain.rule;

/**
 * Ciclo de vida de uma regra.
 *
 * <ul>
 *   <li>{@link #ACTIVE}: conta no score e pode gerar alerta.</li>
 *   <li>{@link #SHADOW}: é avaliada e registrada, mas não conta no score. Regra nova entra assim
 *       até provar que não gera falso positivo demais.</li>
 *   <li>{@link #DISABLED}: não é avaliada. É o "kill switch" de uma regra problemática.</li>
 * </ul>
 */
public enum RuleMode {
    ACTIVE,
    SHADOW,
    DISABLED
}
