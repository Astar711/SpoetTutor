package com.sporttutor.admin;

import com.sporttutor.core.*;
import com.sporttutor.member.api.RosterImport;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class RosterController {
  private final RosterImport roster;

  public RosterController(RosterImport roster) {
    this.roster = roster;
  }

  @PostMapping("/api/v1/roster-preview")
  public List<RosterImport.Row> preview(@AuthenticationPrincipal Actor actor,
      @RequestBody Map<String, Object> body) {
    return roster.preview(actor, new Fields(body));
  }
}
