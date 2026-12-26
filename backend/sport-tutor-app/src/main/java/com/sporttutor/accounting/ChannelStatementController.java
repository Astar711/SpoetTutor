package com.sporttutor.accounting;

import com.sporttutor.core.Actor;
import com.sporttutor.finance.api.ChannelStatements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/finance/statements")
public class ChannelStatementController {
  private final ChannelStatements service;

  public ChannelStatementController(ChannelStatements service) {
    this.service = service;
  }

  public record Window(@NotNull LocalDateTime from, @NotNull LocalDateTime until,
      @NotNull @Size(max=2000) List<ChannelStatements.Entry> entries) {}

  @PostMapping("/mock/compare")
  public ChannelStatements.Comparison compare(@AuthenticationPrincipal Actor actor, @Valid @RequestBody Window body) {
    return service.compare(actor, body.from(), body.until(), body.entries());
  }
}
