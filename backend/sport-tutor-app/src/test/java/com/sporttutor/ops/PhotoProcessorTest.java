package com.sporttutor.ops;

import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.core.Fault;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class PhotoProcessorTest {
  private final Privacy privacy = new Privacy(null, "12".repeat(32));
  private final PhotoProcessor processor = new PhotoProcessor(privacy);

  @Test
  void malformedInputReleasesPermitAndEncryptedPngIsBoundToRecord() throws IOException {
    var invalid = new MockMultipartFile("file", "a.jpg", "image/jpeg", new byte[] {1, 2});
    for (int i = 0; i < 3; i++) {
      assertEquals(400, assertThrows(Fault.class, () -> processor.encrypt(invalid, 1)).status);
    }
    var raw = new ByteArrayOutputStream();
    assertTrue(ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpeg", raw));
    var sealed = processor.encrypt(new MockMultipartFile("file", raw.toByteArray()), 1);
    var plain = privacy.photo(false, 1, sealed);
    assertEquals((byte) 'P', plain[1]);
    assertEquals(3, ImageIO.read(new ByteArrayInputStream(plain)).getWidth());
    assertThrows(IllegalStateException.class, () -> privacy.photo(false, 2, sealed));
  }
}
