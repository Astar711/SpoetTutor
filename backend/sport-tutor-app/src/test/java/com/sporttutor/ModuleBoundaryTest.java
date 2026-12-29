package com.sporttutor;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class ModuleBoundaryTest {
  private static final JavaClasses CODE = new ClassFileImporter()
      .withImportOption(new ImportOption.DoNotIncludeTests())
      .importPackages("com.sporttutor", "com.sportpay.wire");

  @Test
  void memberAndResourceInternalsStayPrivate() {
    for (String module : new String[] {"member", "resource"}) {
      String base = "com.sporttutor." + module;
      noClasses().that().resideOutsideOfPackage(base + "..")
          .should().dependOnClassesThat().resideInAPackage(base + ".internal..")
          .check(CODE);
    }
  }

  @Test
  void sharedInfrastructureDoesNotDependOnBusinessCode() {
    noClasses().that().resideInAPackage("com.sporttutor.core..")
        .should().dependOnClassesThat(resideInAPackage("com.sporttutor..")
            .and(resideOutsideOfPackage("com.sporttutor.core..")))
        .check(CODE);
  }

  @Test
  void paymentProtocolStaysIndependentOfBothApplications() {
    noClasses().that().resideInAPackage("com.sportpay.wire..")
        .should().dependOnClassesThat().resideOutsideOfPackages(
            "java..", "javax.crypto..", "com.sportpay.wire..")
        .check(CODE);
  }
}
