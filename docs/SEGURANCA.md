# Segurança e LGPD

## Princípios

1. **Minimização:** o motor só recebe o que as regras usam, e o cartão já chega tokenizado.
2. **Dado pessoal não vaza para fora do caminho necessário:** métricas, logs, traces e o registro de decisões não carregam CPF, número de cartão nem nome.
3. **Defesa em profundidade:** criptografia em trânsito e em repouso, menor privilégio e auditoria.

## Em trânsito

| Ponto | Proteção |
| --- | --- |
| Produtores → Kafka → serviços | TLS 1.2+; autenticação mTLS ou SASL/IAM (MSK) |
| Serviços → Redis | TLS do ElastiCache + AUTH/RBAC |
| Notificação → provedor de push | HTTPS, credencial no Secrets Manager |
| Admin de regras | HTTPS atrás do gateway interno |

## Em repouso

Kafka (MSK), Redis (ElastiCache), S3 do lake e backups criptografados com chaves do **KMS**, com rotação. O lake usa chave própria, separada da operacional.

## Acesso

- **ACL por tópico:** a detecção lê transações e escreve alertas/decisões; a notificação só lê alertas. Nenhum serviço tem permissão ampla.
- **IAM por serviço** (task role no ECS / IRSA no EKS); segredos no Secrets Manager, nunca em variável fixa ou imagem.
- **Contêineres** sem root (usuário 1001), imagem mínima, varredura de vulnerabilidades no pipeline.

## Dados pessoais no fluxo

| Dado | Onde aparece | Tratamento |
| --- | --- | --- |
| Cartão | Só o token | Tokenização na origem; o motor nunca vê o número |
| Conta | Chave do Kafka, chaves do Redis, alerta | ID interno, não CPF |
| Localização | Redis (última posição, 180 dias de dispositivo) | TTL; sem histórico completo de trajetos |
| Valor e loja | Alerta e push | Push mostra loja e valor, nunca o cartão |
| Decisões | Lake | Só IDs, score, regras e versão |
| Métricas | Prometheus/Datadog | Nenhum identificador (só resultado, gravidade, regra) |
| Logs e traces | Observabilidade | ID do evento; mascaramento de campos sensíveis |

## LGPD

- **Base legal:** definida pelo jurídico. A LGPD prevê prevenção à fraude e segurança do titular, além de execução de contrato e legítimo interesse.
- **Retenção:** cada tópico e chave tem prazo definido (ver ARQUITETURA); nada é guardado "para sempre" por padrão.
- **Explicabilidade (art. 20):** cada alerta e cada decisão registram as regras que dispararam e a versão do conjunto, o que permite revisar uma decisão automatizada contestada.
- **Direitos do titular:** o estado no Redis expira sozinho; o lake precisa de processo de exclusão/anonimização por conta.

## Admin de regras

Mudar uma regra pode desligar a detecção, então é tratado como operação privilegiada.

| Case | Produção |
| --- | --- |
| Chave em header, comparação em tempo constante | OIDC com papel `fraud-rules-admin` |
| — | Aprovação em duas etapas (quem escreve não aprova) |
| Versão sempre crescente, histórico no tópico | Trilha de auditoria (quem, quando, diff) no lake |
| — | Alerta ao desligar regra ou mudar threshold |
| DSL fechada: não executa código | Mantido: regra é dado, nunca script |
