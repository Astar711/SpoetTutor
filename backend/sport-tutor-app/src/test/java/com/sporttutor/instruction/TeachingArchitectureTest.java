package com.sporttutor.instruction;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class TeachingArchitectureTest {
  @Test
  void onlyTeachingApiIsPublicAndDomainStaysPure() {
    var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages("com.sporttutor");
    noClasses().that().resideInAPackage("..teaching..")
        .should().dependOnClassesThat().resideInAPackage("com.sporttutor.ops..").check(code);
    noClasses().that().haveFullyQualifiedName("com.sporttutor.ops.MediaController")
        .should().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
    noClasses().that().resideOutsideOfPackage("..teaching..").should()
        .dependOnClassesThat().resideInAnyPackage("com.sporttutor.teaching", "..teaching.internal..")
        .check(code);
    noClasses().that().resideInAnyPackage("..instruction..", "..teaching.internal.domain..")
        .should().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
    noClasses().that().resideInAPackage("..teaching.internal.domain..").should()
        .dependOnClassesThat().resideInAnyPackage("org.springframework..", "java.sql..", "..trade..")
        .check(code);
    noClasses().that().resideInAPackage("..teaching..").should()
        .dependOnClassesThat().resideInAnyPackage("..trade.internal..", "..booking.internal..")
        .check(code);
  }
}
