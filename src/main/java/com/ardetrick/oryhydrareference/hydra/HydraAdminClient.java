package com.ardetrick.oryhydrareference.hydra;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Data;
import lombok.NonNull;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import okhttp3.OkHttpClient;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Service;
import sh.ory.hydra.ApiException;
import sh.ory.hydra.api.OAuth2Api;
import sh.ory.hydra.model.*;

@Slf4j
@Service
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class HydraAdminClient {

  @NonNull Properties properties;

  // Holds the connection pool, so it is shared by all calls. It is safe for concurrent use.
  OkHttpClient httpClient = new OkHttpClient();

  HydraAdminClient(@NonNull final HydraAdminClient.Properties properties) {
    this.properties = properties;
  }

  // The base path is resolved on every call rather than captured at construction: the bean is
  // built when the Spring context boots, but the configured base path may legitimately change
  // afterwards (integration tests only learn Hydra's randomized port once it is running). A
  // dedicated ApiClient instance also avoids mutating the SDK's global default client.
  private OAuth2Api oAuth2Api() {
    return new OAuth2Api(
        new sh.ory.hydra.ApiClient(httpClient).setBasePath(properties.getBasePath()));
  }

  public List<OAuth2Client> listOAuth2Clients() {
    try {
      return oAuth2Api().listOAuth2Clients(1000L, null, null, null);
    } catch (ApiException e) {
      // No challenge is involved, so unlike the calls below this can never be a stale request.
      throw isOutage(e)
          ? unavailable(e)
          : new RuntimeException("unhandled code: " + e.getCode(), e);
    }
  }

  /**
   * <a
   * href="https://github.com/ory/hydra-client-java/blob/master/docs/OAuth2Api.md#getoauth2loginrequest">...</a>
   */
  public OAuth2LoginRequest getLoginRequest(@NonNull String loginChallenge) {
    return call(loginChallenge, api -> api.getOAuth2LoginRequest(loginChallenge));
  }

  public OAuth2RedirectTo acceptLoginRequest(@NonNull AcceptLoginRequest acceptLoginRequest) {
    val loginChallenge = acceptLoginRequest.loginChallenge();
    val body = OryHydraRequestMapper.map(acceptLoginRequest);

    return call(loginChallenge, api -> api.acceptOAuth2LoginRequest(loginChallenge, body));
  }

  public OAuth2ConsentRequest getConsentRequest(@NonNull String consentChallenge) {
    return call(consentChallenge, api -> api.getOAuth2ConsentRequest(consentChallenge));
  }

  public OAuth2RedirectTo acceptConsentRequest(@NonNull AcceptConsentRequest acceptConsentRequest) {
    val consentChallenge = acceptConsentRequest.consentChallenge();
    val body = OryHydraRequestMapper.map(acceptConsentRequest);

    return call(consentChallenge, api -> api.acceptOAuth2ConsentRequest(consentChallenge, body));
  }

  public OAuth2RedirectTo rejectConsentRequest(@NonNull RejectConsentRequest rejectConsentRequest) {
    val consentChallenge = rejectConsentRequest.consentChallenge();
    val body = OryHydraRequestMapper.map(rejectConsentRequest);

    return call(consentChallenge, api -> api.rejectOAuth2ConsentRequest(consentChallenge, body));
  }

  public OAuth2LogoutRequest getLogoutRequest(@NonNull String logoutChallenge) {
    return call(logoutChallenge, api -> api.getOAuth2LogoutRequest(logoutChallenge));
  }

  public OAuth2RedirectTo acceptLogoutRequest(@NonNull String logoutChallenge) {
    return call(logoutChallenge, api -> api.acceptOAuth2LogoutRequest(logoutChallenge));
  }

  /**
   * Unlike a rejected login or consent, a rejected logout has no redirect: Hydra returns 204 and
   * the session stays alive. Where to send the user afterwards is this app's choice.
   */
  public void rejectLogoutRequest(@NonNull String logoutChallenge) {
    call(
        logoutChallenge,
        api -> {
          api.rejectOAuth2LogoutRequest(logoutChallenge);
          return null;
        });
  }

  @FunctionalInterface
  private interface HydraCall<T> {
    T execute(OAuth2Api api) throws ApiException;
  }

  private <T> T call(String challenge, HydraCall<T> hydraCall) {
    // Hydra answers an empty challenge with the same 400 it uses for a malformed body. Catching it
    // here means a 400 from Hydra is always a bug in this app.
    if (challenge.isBlank()) {
      throw new StaleHydraRequestException("empty challenge", null);
    }

    try {
      return hydraCall.execute(oAuth2Api());
    } catch (ApiException e) {
      throw translate(e);
    }
  }

  private RuntimeException translate(ApiException e) {
    if (isOutage(e)) {
      return unavailable(e);
    }

    val code = e.getCode();

    if (code == 410) {
      val redirectTo = redirectToFrom(e);
      if (redirectTo.isPresent()) {
        return new HydraRequestAlreadyHandledException(redirectTo.get(), e);
      }
    }

    // 404: unknown challenge. 401: expired login or consent challenge, which the SDK docs omit.
    // A 401 or 404 without Hydra's error body came from something else, such as a gateway
    // rejecting credentials or a wrong base path, and must not pass for an expired link.
    if (code == 410 || ((code == 401 || code == 404) && hasHydraErrorBody(e))) {
      return new StaleHydraRequestException("Hydra returned " + code, e);
    }

    return new RuntimeException("unhandled code: " + code, e);
  }

  // The SDK reports code 0 when it got no response at all, such as a refused connection.
  private static boolean isOutage(ApiException e) {
    return e.getCode() == 0 || e.getCode() >= 500;
  }

  private static HydraUnavailableException unavailable(ApiException e) {
    return new HydraUnavailableException("Hydra call failed, code: " + e.getCode(), e);
  }

  private Optional<String> redirectToFrom(ApiException e) {
    try {
      // Hydra 25.4 and 26.2 return a path relative to Hydra's public URL for a handled logout.
      return Optional.ofNullable(OAuth2RedirectTo.fromJson(e.getResponseBody()).getRedirectTo())
          .filter(redirectTo -> !redirectTo.isBlank())
          .map(
              redirectTo ->
                  redirectTo.startsWith("/")
                      ? properties.getPublicBasePath() + redirectTo
                      : redirectTo);
    } catch (IOException | RuntimeException parseFailure) {
      return Optional.empty();
    }
  }

  private static boolean hasHydraErrorBody(ApiException e) {
    try {
      return ErrorOAuth2.fromJson(e.getResponseBody()).getError() != null;
    } catch (IOException | RuntimeException parseFailure) {
      return false;
    }
  }

  @Data
  @org.springframework.context.annotation.Configuration
  @ConfigurationProperties("reference-app.hydra")
  public static class Properties {

    String basePath = "http://localhost:4445";

    // Hydra's public API as the browser reaches it. Used to follow the relative redirects Hydra
    // returns for handled requests, and by the demo pages to build links and exchange codes.
    String publicBasePath = "http://localhost:4444";
  }
}
