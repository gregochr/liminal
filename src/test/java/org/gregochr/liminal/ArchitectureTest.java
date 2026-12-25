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
                .layer("HomeControl").definedBy(ROOT + ".homecontrol..")
                .layer("Session").definedBy(ROOT + ".session..")
                .layer("Properties").definedBy(ROOT + ".properties..")
                .whereLayer("Controller").mayNotBeAccessedByAnyLayer()
                .whereLayer("Config").mayNotBeAccessedByAnyLayer()
                .whereLayer("Service").mayOnlyBeAccessedByLayers("Controller", "Config")
                // The sleep and wake engine, above the clients and the data it keeps.
                .whereLayer("Session").mayOnlyBeAccessedByLayers("Controller", "Config", "Service")
                .whereLayer("Repository").mayOnlyBeAccessedByLayers("Service", "Session")
                .whereLayer("Model")
                .mayOnlyBeAccessedByLayers("Controller", "Service", "Repository", "Session")
                .whereLayer("Properties").mayOnlyBeAccessedByLayers("Service", "Config")
                // The clients of the home-control services: the engine and the services use them.
                .whereLayer("HomeControl").mayOnlyBeAccessedByLayers("Service", "Config", "Session");

        rule.check(production);
    }

    @Test
    void theHomeControlClientsDependOnNoOtherPartOfTheApp() {
        classes().that().resideInAPackage(ROOT + ".homecontrol..")
                .should().onlyDependOnClassesThat().resideOutsideOfPackages(
                        ROOT + ".controller..", ROOT + ".config..", ROOT + ".service..", ROOT + ".repository..",
                        ROOT + ".model..", ROOT + ".properties..", ROOT + ".session..")
                .check(production);
    }

    @Test
    void theSessionEngineUsesNothingAboveIt() {
        classes().that().resideInAPackage(ROOT + ".session..")
                .should().onlyDependOnClassesThat().resideOutsideOfPackages(
                        ROOT + ".controller..", ROOT + ".config..", ROOT + ".service..", ROOT + ".properties..")
                .check(production);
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
                        ROOT + ".config..", ROOT + ".properties..", ROOT + ".homecontrol..", ROOT + ".session..")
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
                        ROOT + ".repository..", ROOT + ".model..", ROOT + ".properties..",
                        ROOT + ".homecontrol..", ROOT + ".session..")
                .should().haveFullyQualifiedName(ROOT + ".LiminalApplication")
                .check(production);
    }

    @Test
    void nothingWritesToStandardStreams() {
        GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS.check(production);
    }

    @Test
    void noClassInjectsIntoFields() {
        // Collaborators arrive through constructors, so a class cannot be built half-wired. This is what Quartz's
        // job factory relies on for AlarmJob and HueFadeStepJob, and there are no exclusions. It covers every
        // production package, the vendored-client adapters under org.gregochr.sonos included.
        JavaClasses everything = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("org.gregochr");

        GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION.check(everything);
    }
}
