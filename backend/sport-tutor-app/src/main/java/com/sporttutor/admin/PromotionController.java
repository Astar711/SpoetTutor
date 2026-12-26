package com.sporttutor.admin;

import com.sporttutor.admin.CommandInput.Result;
import com.sporttutor.core.*;
import com.sporttutor.trade.api.Promotions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/promotions")
public class PromotionController {
  private final CommandInput writes;
  private final Promotions reader;

  public PromotionController(CommandInput writes, Promotions reader) {
    this.writes = writes;
    this.reader = reader;
  }

  public record Campaign(@NotBlank String name, @NotBlank String discount, @NotBlank String threshold,
      @NotNull Integer remaining, @NotBlank String expires, @Positive Long target, @Positive Long product,
      @Pattern(regexp="0|1") String percent, String mode, String begins, @Positive Long campus) {}
  public record Offer(@NotNull @Positive Long product, @NotBlank String name, @NotBlank String price,
      @NotBlank String starts, @NotBlank String ends, @NotNull Integer capacity,
      @NotNull Integer per_family, @Pattern(regexp="0|1") String stackable) {}
  public record Claim(@Positive Long target) {}
  public record Status(@NotNull @Min(0) @Max(1) Integer active, @NotNull @PositiveOrZero Integer revision,
      @Size(max=170) String reason) {}

  @GetMapping("/choices/{collection:offers|coupons}")
  public DirectoryFilter.Page choices(@AuthenticationPrincipal Actor actor, @PathVariable String collection,
      @RequestParam long product, @RequestParam(required=false) Long campus,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    var view = collection.equals("offers") ? Promotions.View.OFFERS : Promotions.View.COUPONS;
    return reader.choices(actor, view, product, campus, new DirectoryFilter(cursor, limit, q));
  }

  @GetMapping("/{collection}")
  public DirectoryFilter.Page list(@AuthenticationPrincipal Actor actor, @PathVariable String collection,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    var view = Promotions.View.valueOf(collection.toUpperCase(java.util.Locale.ROOT));
    return reader.list(actor, view, new DirectoryFilter(cursor, limit, q));
  }

  @PostMapping("/campaigns")
  public Result campaign(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Campaign body) {
    return writes.send(actor, key, "campaign", body, null, null);
  }

  @PostMapping("/offers")
  public Result offer(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Offer body) {
    return writes.send(actor, key, "offer", body, null, null);
  }

  @PostMapping("/campaigns/{id}/claim")
  public Result claim(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Claim body) {
    return writes.send(actor, key, "claim", body, id, null);
  }

  @PostMapping("/campaigns/{id}/status")
  public Result campaignStatus(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Status body) {
    return writes.send(actor, key, "pauseCampaign", body, id, null);
  }

  @PostMapping("/offers/{id}/status")
  public Result offerStatus(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Status body) {
    return writes.send(actor, key, "pauseOffer", body, id, null);
  }
}
