package com.sporttutor.admin;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.core.*;
import com.tngtech.archunit.core.importer.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AdministrationTest {
  @Test
  void protectInternalServicesAndWebAdapters() {
    var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages("com.sporttutor");
    for (String feature : new String[] {"resource", "member"}) {
      noClasses().that().resideOutsideOfPackage(".." + feature + "..")
          .should().dependOnClassesThat().resideInAPackage(".." + feature + ".internal..").check(code);
    }
    noClasses().that().resideInAPackage("com.sporttutor.admin..")
        .should().dependOnClassesThat().haveFullyQualifiedName("com.sporttutor.core.Store").check(code);
  }

  @Test
  void stateChangesDetectABAAndRetainLegacyInput() {
    var row = new Fields(Map.of("active", 1, "revision", 2));
    assertEquals(0, StateChange.resolve(row, new Fields(Map.of())));
    assertEquals(0, StateChange.resolve(row, new Fields(Map.of("active", 0, "revision", 2))));
    for (int old : new int[] {0, 1}) {
      var input = new Fields(Map.of("active", 0, "revision", old));
      assertEquals(409, assertThrows(Fault.class, () -> StateChange.resolve(row, input)).status);
    }
    var noChange = new Fields(Map.of("active", 1, "revision", 2));
    assertThrows(Fault.class, () -> StateChange.resolve(row, noChange));
  }

  @Test
  void directoryBounds() {
    assertEquals("李", new DirectoryFilter(null, 50, " 李 ").q());
    assertThrows(Fault.class, () -> new DirectoryFilter(0L, 10, ""));
    assertThrows(Fault.class, () -> new DirectoryFilter(null, 51, null));
    assertThrows(Fault.class, () -> new DirectoryFilter(null, 10, "x".repeat(65)));
  }
}
