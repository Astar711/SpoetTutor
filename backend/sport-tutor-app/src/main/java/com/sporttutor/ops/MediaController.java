package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.member.api.FamilyProfiles;
import com.sporttutor.teaching.api.TeachingQueries;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class MediaController {
  private final FamilyProfiles families;
  private final TeachingQueries teaching;
  private final Privacy privacy;
  private final PhotoStorage storage;
  private final Accounts accounts;
  private final java.util.concurrent.Semaphore decoders = new java.util.concurrent.Semaphore(2);

  public MediaController(FamilyProfiles families, TeachingQueries teaching, Privacy privacy,
      PhotoStorage storage, Accounts accounts) {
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
      throws Exception {
    a.demand("photoWrite");
    accounts.limit("media:" + a.uid(), 8);
    if (!decoders.tryAcquire()) throw new Fault(429, "图片处理繁忙");
    try {
      long child = teaching.photoOwner(a, id);
      try (var stream = file.getInputStream();
          var input = javax.imageio.ImageIO.createImageInputStream(stream)) {
        var readers = javax.imageio.ImageIO.getImageReaders(input);
        valid(readers.hasNext(), "请选择 JPG 或 PNG");
        var reader = readers.next();
        try {
          reader.setInput(input);
          valid(
              Set.of("JPEG", "PNG").contains(reader.getFormatName().toUpperCase())
                  && (long) reader.getWidth(0) * reader.getHeight(0) <= 6000000,
              "图片尺寸或格式不支持");
          var out = new java.io.ByteArrayOutputStream();
          javax.imageio.ImageIO.write(reader.read(0), "png", out);
          valid(out.size() < 8000000, "请压缩图片");
          storage.attach(a, child, id, privacy.photo(true, id, out.toByteArray()));
        } finally {
          reader.dispose();
        }
      }
      return Map.of("ok", true);
    } catch (javax.imageio.IIOException ex) {
      throw new Fault(400, "图片内容损坏");
    } finally {
      decoders.release();
    }
  }

  @GetMapping("/photos/{id}")
  ResponseEntity<byte[]> photo(@AuthenticationPrincipal Actor a, @PathVariable long id) {
    a.demand("photoRead");
    accounts.limit("photo:" + a.uid(), 50);
    byte[] raw = teaching.photo(a, id);
    if (raw == null) throw new Fault(404, "照片不存在");
    byte[] bytes = privacy.photo(false, id, raw);
    storage.audit(a, "photoRead", id);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.IMAGE_PNG)
        .body(bytes);
  }
}
