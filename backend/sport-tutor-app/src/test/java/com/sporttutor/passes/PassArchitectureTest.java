package com.sporttutor.passes;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class PassArchitectureTest {
  @Test
  void domainAndHttpDoNotDependOnPersistence() {
    var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages("com.sporttutor");
    noClasses().that().resideInAnyPackage("..passbook.domain..", "com.sporttutor.passes..")
        .should().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
    noClasses().that().resideInAPackage("..passbook.domain..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework..",
            "java.sql..", "..trade.api..", "..teaching..").check(code);
    noClasses().that().resideInAPackage("..passbook..")
        .should().dependOnClassesThat().resideInAnyPackage("..trade.internal.order..",
            "..trade.internal.payment..", "..trade.internal.refund..").check(code);
  }
}
