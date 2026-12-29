package com.sporttutor.ops;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.member.api.FamilyProfiles;
import com.sporttutor.teaching.api.TeachingMedia;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class MediaController {
  private final FamilyProfiles families;
  private final TeachingMedia teaching;
  private final Privacy privacy;
  private final PhotoStorage storage;
  private final Accounts accounts;
  private final PhotoProcessor processor;

  public MediaController(FamilyProfiles families, TeachingMedia teaching, Privacy privacy,
      PhotoStorage storage, Accounts accounts, PhotoProcessor processor) {
    this.processor = processor;
    this.families = families;
    this.teaching = teaching;
    this.privacy = privacy;
    this.storage = storage;
    this.accounts = accounts;
  }

  @PostMapping("/emergency")
  ResponseEntity<?> reveal(
      @AuthenticationPrincipal Actor a, @RequestBody Map<String, Object> body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(families.emergency(a, new Fields(body)));
  }

  @PostMapping("/photos/{id}")
  Object attach(
      @AuthenticationPrincipal Actor a, @PathVariable long id, @RequestParam MultipartFile file)
      throws IOException {
    a.demand("photoWrite");
    accounts.limit("media:" + a.uid(), 8);
    var upload = teaching.prepare(a, id);
    byte[] encrypted = processor.encrypt(file, id);
    storage.attach(a, upload, encrypted);
    return Map.of("ok", true);
  }

  @GetMapping("/photos/{id}")
  ResponseEntity<byte[]> photo(@AuthenticationPrincipal Actor a, @PathVariable long id) {
    a.demand("photoRead");
    accounts.limit("photo:" + a.uid(), 50);
    byte[] raw = teaching.read(a, id);
    if (raw == null) throw new Fault(404, "照片不存在");
    byte[] bytes = privacy.photo(false, id, raw);
    storage.audit(a, "photoRead", id);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.IMAGE_PNG)
        .body(bytes);
  }
}
