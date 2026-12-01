package br.com.fraudengine.core.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Executa a regra de dependência da Clean Architecture: as setas só apontam para dentro.
 *
 * <pre>
 *   infrastructure  →  application  →  domain
 * </pre>
 *
 * Se alguém importar o Jackson no domínio, ou o Kafka numa porta, o build quebra.
 */
@AnalyzeClasses(packages = "br.com.fraudengine.core", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String DOMAIN = "br.com.fraudengine.core.domain..";
    private static final String APPLICATION = "br.com.fraudengine.core.application..";
    private static final String INFRASTRUCTURE = "br.com.fraudengine.core.infrastructure..";

    @ArchTest
    static final ArchRule dominioNaoDependeDeNada = noClasses().that().resideInAPackage(DOMAIN)
            .should().dependOnClassesThat().resideInAnyPackage(APPLICATION, INFRASTRUCTURE)
            .because("o domínio é o centro: não conhece casos de uso nem adaptadores");

    @ArchTest
    static final ArchRule aplicacaoNaoDependeDeInfraestrutura = noClasses().that().resideInAPackage(APPLICATION)
            .should().dependOnClassesThat().resideInAPackage(INFRASTRUCTURE)
            .because("a aplicação fala com o mundo só por portas; quem implementa é a infraestrutura");

    @ArchTest
    static final ArchRule dominioEAplicacaoSemFramework = noClasses()
            .that().resideInAnyPackage(DOMAIN, APPLICATION)
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.fasterxml..", "org.apache.kafka..", "redis..", "io.quarkus..", "jakarta..",
                    "io.micrometer..", "io.opentelemetry..", "org.eclipse.microprofile..")
            .because("o núcleo de negócio não conhece framework, serialização, broker nem banco");

    @ArchTest
    static final ArchRule portasDeSaidaSaoInterfaces = com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes()
            .that().resideInAPackage("br.com.fraudengine.core.application.port..")
            .should().beInterfaces()
            .because("porta é contrato; implementação é adaptador");

    @ArchTest
    static final ArchRule semCiclosEntreSubpacotesDoDominio = slices()
            .matching("br.com.fraudengine.core.domain.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule semCiclosEntreSubpacotesDaAplicacao = slices()
            .matching("br.com.fraudengine.core.application.(*)..").should().beFreeOfCycles();
}
