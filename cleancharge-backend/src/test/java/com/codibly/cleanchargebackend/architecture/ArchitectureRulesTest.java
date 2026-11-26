package com.codibly.cleanchargebackend.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ArchitectureRulesTest {

    private static final String BASE_PACKAGE = "com.codibly.cleanchargebackend";
    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages(BASE_PACKAGE);

    @Test
    void featureDependenciesFollowTheIntendedDirection() {
        noClasses().that().resideInAPackage("..energy..")
                .should().dependOnClassesThat().resideInAnyPackage("..planner..", "..overview..")
                .check(PRODUCTION_CLASSES);

        noClasses().that().resideInAPackage("..planner..")
                .should().dependOnClassesThat().resideInAPackage("..overview..")
                .check(PRODUCTION_CLASSES);

        noClasses().that().resideInAnyPackage("..geography..", "..shared..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("..energy..", "..planner..", "..overview..")
                .check(PRODUCTION_CLASSES);

        slices().matching(BASE_PACKAGE + ".(*)..").should().beFreeOfCycles().check(PRODUCTION_CLASSES);
    }

    @Test
    void domainPackagesStayIndependentOfFrameworkAndTransportCode() {
        noClasses().that().resideInAnyPackage("..energy.domain..", "..planner.domain..", "..geography.domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework..",
                        "com.fasterxml.jackson..",
                        "tools.jackson..",
                        "..api..",
                        "..infrastructure.."
                )
                .check(PRODUCTION_CLASSES);
    }
}
