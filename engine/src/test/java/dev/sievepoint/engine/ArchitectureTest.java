package dev.sievepoint.engine;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.importer.ImportOption.DoNotIncludeTests;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "dev.sievepoint", importOptions = DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule rulesKnowNothingButJava = classes()
            .that()
            .resideInAPackage("dev.sievepoint.domain..")
            .should()
            .onlyDependOnClassesThat()
            .resideInAnyPackage("dev.sievepoint.domain..", "java..");
}
