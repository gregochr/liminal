package org.gregochr.liminal;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * The shape of the code, checked on every build: controllers call services, services call
 * repositories, nothing calls back up, and no package depends on one that depends on it.
 * A wake-up app that must work unattended cannot afford a layering that erodes silently.
 */
class ArchitectureTest {

    private static final String ROOT = "org.gregochr.liminal";

    private static JavaClasses production;

    @BeforeAll
    static void importProductionClasses() {
        production = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    @Test
    void layersOnlyDependDownwards() {
        // Config (security wiring, HTTP clients, error handlers) sits on top of services, and the
        // typed @ConfigurationProperties classes sit below them, so the two never form a cycle.
        ArchRule rule = layeredArchitecture()
                .consideringOnlyDependenciesInLayers()
                .layer("Controller").definedBy(ROOT + ".controller..")
                .layer("Config").definedBy(ROOT + ".config..")
                .layer("Service").definedBy(ROOT + ".service..")
                .layer("Repository").definedBy(ROOT + ".repository..")
                .layer("Model").definedBy(ROOT + ".model..")
                .layer("Properties").definedBy(ROOT + ".properties..")
                .whereLayer("Controller").mayNotBeAccessedByAnyLayer()
                .whereLayer("Config").mayNotBeAccessedByAnyLayer()
                .whereLayer("Service").mayOnlyBeAccessedByLayers("Controller", "Config")
                .whereLayer("Repository").mayOnlyBeAccessedByLayers("Service")
                .whereLayer("Model").mayOnlyBeAccessedByLayers("Controller", "Service", "Repository")
                .whereLayer("Properties").mayOnlyBeAccessedByLayers("Service", "Config");

        rule.check(production);
    }

    @Test
    void controllersDoNotTouchRepositories() {
        classes().that().resideInAPackage(ROOT + ".controller..")
                .should().onlyDependOnClassesThat().resideOutsideOfPackage(ROOT + ".repository..")
                .check(production);
    }

    @Test
    void modelDependsOnNoOtherLayer() {
        classes().that().resideInAPackage(ROOT + ".model..")
                .should().onlyDependOnClassesThat().resideOutsideOfPackages(
                        ROOT + ".controller..", ROOT + ".service..", ROOT + ".repository..",
                        ROOT + ".config..", ROOT + ".properties..")
                .check(production);
    }

    @Test
    void packagesAreFreeOfCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(production);
    }

    @Test
    void everyClassLivesInAKnownPackage() {
        classes().that().resideOutsideOfPackages(
                        ROOT + ".controller..", ROOT + ".config..", ROOT + ".service..",
                        ROOT + ".repository..", ROOT + ".model..", ROOT + ".properties..")
                .should().haveFullyQualifiedName(ROOT + ".LiminalApplication")
                .check(production);
    }

    @Test
    void nothingWritesToStandardStreams() {
        GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS.check(production);
    }
}
