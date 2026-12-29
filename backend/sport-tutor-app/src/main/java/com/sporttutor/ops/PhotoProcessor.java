package com.sporttutor.ops;

import static com.sporttutor.core.Fault.valid;

import com.sporttutor.core.Fault;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Semaphore;
import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class PhotoProcessor {
  private final Semaphore decoders = new Semaphore(2);
  private final Privacy privacy;

  public PhotoProcessor(Privacy privacy) {
    this.privacy = privacy;
  }

  // Neither the preflight nor the write transaction spans image processing.
  public byte[] encrypt(MultipartFile file, long record) throws IOException {
    if (!decoders.tryAcquire()) throw new Fault(429, "图片处理繁忙");
    try (var stream = file.getInputStream(); var input = new MemoryCacheImageInputStream(stream)) {
      var readers = ImageIO.getImageReaders(input);
      valid(readers.hasNext(), "请选择 JPG 或 PNG");
      var reader = readers.next();
      try {
        reader.setInput(input);
        valid(Set.of("JPEG", "PNG").contains(reader.getFormatName().toUpperCase(Locale.ROOT))
            && (long) reader.getWidth(0) * reader.getHeight(0) <= 6_000_000,
            "图片尺寸或格式不支持");
        var out = new ByteArrayOutputStream();
        try (var png = new MemoryCacheImageOutputStream(out)) {
          if (!ImageIO.write(reader.read(0), "png", png)) throw new IOException("Missing PNG encoder");
        }
        valid(out.size() < 8_000_000, "请压缩图片");
        return privacy.photo(true, record, out.toByteArray());
      } finally {
        reader.dispose();
      }
    } catch (IIOException ex) {
      throw new Fault(400, "图片内容损坏");
    } finally {
      decoders.release();
    }
  }
}
