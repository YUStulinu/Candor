package com.candor;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/** The package structure is a design decision; these rules keep it from eroding. */
class ArchitectureTest {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.candor");

    @Test
    void featurePackagesHaveNoCycles() {
        slices().matching("com.candor.(*)..").should().beFreeOfCycles().check(CLASSES);
    }

    @Test
    void theMatchingDomainIsPlainJava() {
        // The verification and scoring rules don't know about Spring, the database or the AI provider.
        classes().that().resideInAPackage("com.candor.matching..")
                .should().onlyDependOnClassesThat()
                .resideInAnyPackage("com.candor.matching..", "java..", "com.fasterxml.jackson.annotation..")
                .check(CLASSES);
    }

    @Test
    void onlyTheAiPackageTalksToTheAnthropicSdk() {
        noClasses().that().resideOutsideOfPackage("com.candor.ai..")
                .should().dependOnClassesThat().resideInAPackage("com.anthropic..")
                .check(CLASSES);
    }

    @Test
    void featuresDoNotDependOnTheCompositionLayer() {
        noClasses().that().resideOutsideOfPackages("com.candor.workspace..", "com.candor.backup..")
                .should().dependOnClassesThat().resideInAnyPackage("com.candor.workspace..", "com.candor.backup..")
                .check(CLASSES);
    }

    @Test
    void controllersDoNotUseSpringDataRepositoriesDirectly() {
        noClasses().that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .check(CLASSES);
    }
}
