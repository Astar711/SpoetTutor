package com.sporttutor.calendar;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Supplement ArchUnit with a regression check for literal DML. Dynamic SQL needs review. */
class WriteOwnershipTest {
  private static final Pattern WRITE = Pattern.compile(
      "(?i)\\b(?:update|insert\\s+into|delete\\s+from|replace\\s+into)\\s+" +
      "\u0060?(booking_entry|booking_request|booking_watch|member_role|trade_pass|finance_bill)\\b");

  private static Path backendRoot() {
    Path root = Path.of("").toAbsolutePath();
    while (root != null && !Files.isDirectory(root.resolve("sport-tutor-booking"))) root = root.getParent();
    if (root == null && Files.isDirectory(Path.of("backend/sport-tutor-booking"))) root = Path.of("backend");
    assertNotNull(root, "Run against the multi-module source tree");
    return root;
  }

  @Test
  void bookingCommandSqlDoesNotBypassTradePolicy() throws IOException {
    Path dir = backendRoot().resolve("sport-tutor-booking/src/main/java");
    var terms = Pattern.compile("(?i)\\btrade_(order|pass)\\b");
    var exceptions = new TreeSet<String>();
    try (var files = Files.walk(dir)) {
      for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
        if (terms.matcher(Files.readString(file)).find()) exceptions.add(file.getFileName().toString());
      }
    }
    // The paged alternatives read model retains the projection join, never a locking read.
    exceptions.remove("Timetable.java");
    assertTrue(exceptions.isEmpty(), exceptions.toString());
  }

  @Test
  void writesBelongToTheOwningModule() throws IOException {
    Path root = backendRoot();
    var violations = new ArrayList<String>();
    int found = 0;
    try (var modules = Files.newDirectoryStream(root, "sport-tutor-*")) {
      for (Path module : modules) {
        try (var sources = Files.walk(module.resolve("src/main/java"))) {
          for (Path file : sources.filter(p -> p.toString().endsWith(".java")).toList()) {
            String sql = Files.readString(file).replaceAll("\"\\s*\\+\\s*\"", "");
            var matcher = WRITE.matcher(sql);
            while (matcher.find()) {
              found++;
              String table = matcher.group(1).toLowerCase(Locale.ROOT);
              String owner = "sport-tutor-" + table.substring(0, table.indexOf('_'));
              if (!module.endsWith(owner)) violations.add(file.getFileName() + " writes " + table);
            }
          }
        }
      }
    }
    assertTrue(found > 0);
    assertEquals(List.of(), violations);
  }
}
