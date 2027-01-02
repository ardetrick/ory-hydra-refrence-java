package com.ardetrick.oryhydrareference.demo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import lombok.val;

/** Proof Key for Code Exchange (RFC 7636), using the S256 challenge method. */
final class Pkce {

  private static final SecureRandom SECURE_RANDOM = new SecureRandom();

  private Pkce() {}

  /** 256 random bits, base64url encoded. Also suitable as an OAuth state value. */
  static String randomToken() {
    val bytes = new byte[32];
    SECURE_RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  static String challenge(String codeVerifier) {
    try {
      val digest =
          MessageDigest.getInstance("SHA-256")
              .digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Every Java platform provides SHA-256", e);
    }
  }
}
