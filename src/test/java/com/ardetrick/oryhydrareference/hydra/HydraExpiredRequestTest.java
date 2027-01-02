package com.ardetrick.oryhydrareference.hydra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ardetrick.testcontainers.OryHydraContainer;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Hydra's status code for an expired challenge (401) is missing from its SDK docs, so it is checked
 * against a real Hydra. This needs its own container because the lifespan is a server setting.
 */
class HydraExpiredRequestTest {

  @Test
  void expiredLoginChallengeIsStale() throws Exception {
    try (var hydra =
        OryHydraContainer.builder()
            .urlsLogin("http://app.example/login")
            .urlsConsent("http://app.example/consent")
            .urlsSelfIssuer("http://issuer.example")
            .env("TTL_LOGIN_CONSENT_REQUEST", "1s")
            .client(
                client ->
                    client
                        .clientId("client")
                        .clientSecret("client-secret")
                        .redirectUris("http://app.example/callback")
                        .grantTypes("authorization_code")
                        .responseTypes("code")
                        .scope("openid"))
            .build()) {
      hydra.start();
      var properties = new HydraAdminClient.Properties();
      properties.setBasePath(hydra.adminBaseUriString());
      var client = new HydraAdminClient(properties);

      var loginRedirect =
          HttpClient.newHttpClient()
              .send(
                  HttpRequest.newBuilder(
                          URI.create(
                              hydra.publicBaseUriString()
                                  + "/oauth2/auth?client_id=client&response_type=code&scope=openid"
                                  + "&state=12345678901234567890"
                                  + "&redirect_uri=http://app.example/callback"))
                      .build(),
                  HttpResponse.BodyHandlers.discarding())
              .headers()
              .firstValue("location")
              .orElseThrow();
      // Decoded, as Spring does for the controllers: the challenge can end in "=" padding, and
      // Hydra answers 404 rather than 401 if it receives that still percent-encoded.
      var challenge =
          URLDecoder.decode(
              UriComponentsBuilder.fromUriString(loginRedirect)
                  .build()
                  .getQueryParams()
                  .getFirst("login_challenge"),
              StandardCharsets.UTF_8);
      assertThat(challenge).isNotBlank();

      Thread.sleep(Duration.ofSeconds(3));

      // The cause distinguishes "expired" from a challenge that was mangled on the way here.
      assertThatThrownBy(() -> client.getLoginRequest(challenge))
          .isInstanceOf(StaleHydraRequestException.class)
          .hasMessageContaining("401");
      assertThatThrownBy(
              () ->
                  client.acceptLoginRequest(
                      AcceptLoginRequest.builder().loginChallenge(challenge).subject("s").build()))
          .isInstanceOf(StaleHydraRequestException.class)
          .hasMessageContaining("401");
    }
  }
}
