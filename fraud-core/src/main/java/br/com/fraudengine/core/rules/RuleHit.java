package br.com.fraudengine.core.rules;

/** Uma regra que disparou: o "porquê" do alerta. */
public record RuleHit(String ruleId, String description, int weight) {
}
