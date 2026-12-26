package com.sporttutor.calendar;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class BookingArchitectureTest {
  @Test
  void bookingOnlyExposesItsApiToOtherModules() {
    var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages("com.sporttutor");
    noClasses().that().resideOutsideOfPackage("..booking..").should().dependOnClassesThat()
        .resideInAnyPackage("com.sporttutor.booking", "..booking.internal..").check(code);
    noClasses().that().resideInAPackage("..booking.internal.domain..").should()
        .dependOnClassesThat().resideOutsideOfPackages("java..","..booking.internal.domain..")
        .check(code);
    noClasses().that().resideInAPackage("com.sporttutor.calendar..").should()
        .dependOnClassesThat().resideInAnyPackage("org.springframework.jdbc..","java.sql..")
        .check(code);
    noClasses().that().resideInAPackage("com.sporttutor.calendar..").should()
        .dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
  }
}
