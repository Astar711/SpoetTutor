package com.sportpay.wire;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Loopback-only simulation. Bind each response to the exact signed request, including its nonce. */
public final class ChannelWire implements AutoCloseable {
  public static final String HEADER = "X-Sport-Receipt";
  private final SecretKeySpec key;
  private final URI peer;
  private final HttpClient http;

  public ChannelWire(String endpoint, String secret) {
    peer = URI.create(endpoint);
    if (!endpoint.matches("http://127\\.0\\.0\\.1:[0-9]{4,5}") || peer.getPort() < 1024
        || peer.getPort() > 65535 || !secret.matches("[a-fA-F0-9]{64}"))
      throw new IllegalArgumentException("Use an isolated loopback endpoint and a fresh 32-byte key");
    key = new SecretKeySpec(HexFormat.of().parseHex(secret), "HmacSHA256");
    http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
        .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(800)).build();
  }

  private byte[] signature(String route, String nonce, String body) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      return mac.doFinal((route + "\n" + nonce + "\n" + body).getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public String sign(String route, String body) {
    var nonce = Instant.now().getEpochSecond() + "." + UUID.randomUUID();
    return nonce + "." + HexFormat.of().formatHex(signature(route, nonce, body));
  }

  public String verify(String route, String body, String header) {
    if (header == null || !header.matches("[0-9]{10}\\.[a-f0-9-]{36}\\.[a-f0-9]{64}"))
      throw new SecurityException("Invalid envelope");
    var nonce = header.substring(0, 47);
    if (Math.abs(Instant.now().getEpochSecond() - Long.parseLong(nonce.substring(0, 10))) > 60
        || !MessageDigest.isEqual(signature(route, nonce, body), HexFormat.of().parseHex(header.substring(48))))
      throw new SecurityException("Untrusted envelope");
    return nonce;
  }

  public String post(String route, String body) {
    if (!Set.of("/channel/find","/channel/submit","/channel/statement","/callbacks/settlement").contains(route))
      throw new IllegalArgumentException("Invalid channel route");
    var auth = sign(route, body);
    var request = HttpRequest.newBuilder(peer.resolve(route)).timeout(Duration.ofSeconds(2))
        .header(HEADER, auth).header("Content-Type", "text/plain;charset=UTF-8")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    var pending = http.sendAsync(request, info -> {
      var bytes = info.headers().firstValueAsLong("Content-Length").orElse(-1);
      if (info.statusCode()!=200 || bytes<0 || bytes>65536)
        throw new IllegalStateException("Invalid receipt length or status");
      return HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
    });
    try {
      var response = pending.get(2500,TimeUnit.MILLISECONDS);
      if (response.statusCode() != 200 || response.body().length() > 65536)
        throw new IllegalStateException("Channel unavailable");
      verify("reply/" + auth, response.body(), response.headers().firstValue(HEADER).orElse(null));
      return response.body();
    } catch (InterruptedException e) {
      pending.cancel(true);
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted", e);
    } catch (ExecutionException | TimeoutException e) {
      pending.cancel(true);
      throw new IllegalStateException("Channel outcome unknown", e);
    }
  }

  @Override public void close() { http.close(); }
}
