package com.sporttutor.ops;

import com.sporttutor.core.Actor;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/closure")
public class ClosureController {
  private final Closure closure;

  public ClosureController(Closure closure) {
    this.closure = closure;
  }

  @GetMapping
  public Map<String, Object> preview(@AuthenticationPrincipal Actor actor) {
    return closure.preview(actor);
  }

  @PostMapping
  public Map<String, String> request(@AuthenticationPrincipal Actor actor,
      @RequestBody Map<String, Object> body) {
    return closure.request(actor, body);
  }
}
