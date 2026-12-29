package com.sporttutor.order;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class OrderArchitectureTest {
  @Test
  void enforceOrderBoundaries() {
    var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages("com.sporttutor");
    noClasses().that().resideOutsideOfPackage("..trade..")
        .should().dependOnClassesThat().resideInAPackage("..trade.internal..").check(code);
    noClasses().that().resideInAPackage("..trade.internal.order.domain..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "java.sql..",
            "..booking..", "..member..").check(code);
    noClasses().that().haveFullyQualifiedName("com.sporttutor.Dashboard")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework.jdbc..", "java.sql..")
        .orShould().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
    noClasses().that().resideInAPackage("com.sporttutor.order..")
        .should().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
    noClasses().that().resideInAPackage("..trade..")
        .should().dependOnClassesThat().resideInAnyPackage("com.sporttutor.booking", "..booking.internal..").check(code);
    noClasses().that().resideInAPackage("..trade.internal.order.domain..")
        .should().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
  }
}
