package com.ardetrick.oryhydrareference.demo;

import java.io.Serializable;

/**
 * What the demo client remembers about a flow between redirecting the browser to Hydra and
 * exchanging the code. {@code code} is null until Hydra redirects back.
 */
public record PendingAuthorization(
    String clientId, String redirectUri, String codeVerifier, String code) implements Serializable {

  PendingAuthorization withCode(String newCode) {
    return new PendingAuthorization(clientId, redirectUri, codeVerifier, newCode);
  }
}
