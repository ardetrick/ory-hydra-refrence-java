package com.ardetrick.oryhydrareference.demo;

import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.springframework.stereotype.Service;

/**
 * Performs the authorization code exchange (RFC 6749 section 4.1.3) for the demo callback page. In
 * a real deployment this request is made by the client application's backend; it lives here only so
 * the demo flow can finish in the browser. The response, success or failure, is returned
 * pretty-printed so the page can show exactly what the token endpoint said.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DemoTokenExchangeService {

  static ObjectMapper objectMapper = new ObjectMapper();
  static HttpClient httpClient =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  @NonNull HydraAdminClient.Properties properties;

  public ExchangeResult exchange(
      @NonNull final PendingAuthorization authorization, @NonNull final String clientSecret) {
    val form =
        "grant_type=authorization_code"
            + "&code="
            + URLEncoder.encode(authorization.code(), StandardCharsets.UTF_8)
            + "&redirect_uri="
            + URLEncoder.encode(authorization.redirectUri(), StandardCharsets.UTF_8)
            + "&client_id="
            + URLEncoder.encode(authorization.clientId(), StandardCharsets.UTF_8)
            + "&code_verifier="
            + URLEncoder.encode(authorization.codeVerifier(), StandardCharsets.UTF_8);
    val basicAuth =
        Base64.getEncoder()
            .encodeToString(
                (authorization.clientId() + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
    val request =
        HttpRequest.newBuilder(URI.create(properties.getPublicBasePath() + "/oauth2/token"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Authorization", "Basic " + basicAuth)
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build();

    try {
      return toResult(httpClient.send(request, HttpResponse.BodyHandlers.ofString()));
    } catch (IOException e) {
      log.warn("No response from the token endpoint", e);
      return new ExchangeResult.NoResponse();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new RuntimeException("Token exchange interrupted", e);
    }
  }

  private static ExchangeResult toResult(HttpResponse<String> response) {
    val json = parseJsonObject(response.body());
    if (response.statusCode() != 200 || json.filter(j -> j.hasNonNull("access_token")).isEmpty()) {
      return new ExchangeResult.Failed(
          response.statusCode(), json.map(JsonNode::toPrettyString).orElse(response.body()));
    }
    val tokens = json.get();
    return new ExchangeResult.TokensIssued(
        tokens.toPrettyString(),
        tokens.hasNonNull("id_token") ? decodeJwtPayload(tokens.get("id_token").asText()) : null);
  }

  // Error responses can come from a proxy in front of Hydra, so the body is not always JSON.
  private static Optional<JsonNode> parseJsonObject(String body) {
    try {
      return Optional.of(objectMapper.readTree(body)).filter(JsonNode::isObject);
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }

  // Split-and-decode is enough to *display* claims; verifying the signature against the JWKS is a
  // client responsibility deliberately not demoed here.
  private static String decodeJwtPayload(String jwt) {
    val parts = jwt.split("\\.");
    if (parts.length < 2) {
      return null;
    }
    val payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
    return parseJsonObject(payload).map(JsonNode::toPrettyString).orElse(null);
  }
}
