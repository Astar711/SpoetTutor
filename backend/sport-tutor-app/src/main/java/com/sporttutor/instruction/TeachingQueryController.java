package com.sporttutor.instruction;

import com.sporttutor.core.Actor;
import com.sporttutor.teaching.api.TeachingQueries;
import com.sporttutor.teaching.api.TeachingQueries.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/teaching")
public class TeachingQueryController {
  private final TeachingQueries teaching;

  public TeachingQueryController(TeachingQueries teaching) {
    this.teaching = teaching;
  }

  @GetMapping("/records")
  public Page<Growth> records(@AuthenticationPrincipal Actor actor,
      @RequestParam(required = false) Long cursor, @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) String q, @RequestParam(required = false) Long child,
      @RequestParam(required = false) Kind kind) {
    return teaching.records(actor, new Filter(cursor, limit, q, child), kind);
  }

  @GetMapping("/records/{id}")
  public Growth record(@AuthenticationPrincipal Actor actor, @PathVariable long id) {
    return teaching.record(actor, id);
  }

  @GetMapping("/assignments")
  public Page<Assignment> assignments(@AuthenticationPrincipal Actor actor,
      @RequestParam(required = false) Long cursor, @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) String q, @RequestParam(required = false) Long child,
      @RequestParam(required = false) State state) {
    return teaching.assignments(actor, new Filter(cursor, limit, q, child), state);
  }

  @GetMapping("/assignments/{id}")
  public Assignment assignment(@AuthenticationPrincipal Actor actor, @PathVariable long id) {
    return teaching.assignment(actor, id);
  }

  @GetMapping("/standards")
  public Page<Standard> standards(@AuthenticationPrincipal Actor actor,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) String q) {
    return teaching.standards(actor, cursor, limit, q);
  }

  @GetMapping("/learners")
  public Page<Learner> learners(@AuthenticationPrincipal Actor actor,
      @RequestParam(required = false) Long cursor, @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) String q) {
    return teaching.learners(actor, cursor, limit, q);
  }
}
