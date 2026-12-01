package br.com.fraudengine.notification.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** Adaptadores de saída não conhecem os de entrada, e nenhum adaptador conhece o modelo de outro serviço. */
@AnalyzeClasses(packages = "br.com.fraudengine.notification", importOptions = ImportOption.DoNotIncludeTests.class)
class AdapterArchitectureTest {

    @ArchTest
    static final ArchRule saidaNaoConheceEntrada = noClasses()
            .that().resideInAPackage("..adapter.out..")
            .should().dependOnClassesThat().resideInAPackage("..adapter.in..");

    @ArchTest
    static final ArchRule infraestruturaNaoConheceAdaptadores = noClasses()
            .that().resideInAPackage("..infrastructure..")
            .should().dependOnClassesThat().resideInAPackage("..adapter..");

    @ArchTest
    static final ArchRule adaptadoresUsamPortasDeEntradaENaoOsServicos = noClasses()
            .that().resideInAPackage("..adapter.in..")
            .should().dependOnClassesThat().haveSimpleNameEndingWith("Service")
            .because("adaptador de entrada chama a porta (UseCase), nunca a implementação");
}
