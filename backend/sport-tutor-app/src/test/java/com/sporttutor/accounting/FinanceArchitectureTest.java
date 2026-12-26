package com.sporttutor.accounting;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class FinanceArchitectureTest {
  @Test
  void financeOwnsItsLedgerAndKeepsTheDomainIndependent() {
    var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages("com.sporttutor");
    noClasses().that().resideOutsideOfPackage("..finance..")
        .should().dependOnClassesThat().resideInAPackage("..finance.internal..").check(code);
    noClasses().that().resideInAPackage("..finance..").should().dependOnClassesThat()
        .resideInAnyPackage("..teaching..", "..trade..", "..booking..", "..ops..").check(code);
    noClasses().that().resideInAnyPackage("..finance.internal.domain..", "..accounting..")
        .should().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
    noClasses().that().resideInAPackage("..finance.internal.domain..").should()
        .dependOnClassesThat().resideInAnyPackage("org.springframework..", "java.sql..").check(code);
  }
}
