package com.ardetrick.oryhydrareference.demo;

import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import jakarta.servlet.http.HttpSession;
import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.val;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.util.UriComponentsBuilder;
import sh.ory.hydra.model.OAuth2Client;

/**
 * The landing page: lists registered OAuth2 clients with ready-to-click links that start a real
 * authorization code flow. Demonstration purposes only — a production Hydra deployment has no page
 * like this.
 */
@RequiredArgsConstructor
@Controller
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DemoController {

  @NonNull HydraAdminClient hydraAdminClient;
  @NonNull HydraAdminClient.Properties properties;
  @NonNull PendingAuthorizationStore pendingAuthorizations;

  @GetMapping("/")
  public ModelAndView landingPage() {
    val appCallbackUri = appCallbackUri();

    val clients =
        hydraAdminClient.listOAuth2Clients().stream()
            .map(
                client ->
                    new MvcClient(
                        client.getClientName(),
                        client.getClientId(),
                        client.getRedirectUris().stream()
                            .map(redirectUri -> startLink(client, redirectUri, appCallbackUri))
                            .toList()))
            .toList();

    return new ModelAndView("demo").addObject("clients", clients);
  }

  /**
   * Starts a flow that ends on this app's own callback page. The state and PKCE verifier are
   * created here, on click, rather than when the landing page renders, so every click gets its own
   * pair and page views that start nothing store nothing.
   */
  @GetMapping("/demo/start")
  public RedirectView start(@RequestParam("client_id") String clientId, HttpSession session) {
    val redirectUri = appCallbackUri();
    return hydraAdminClient.listOAuth2Clients().stream()
        .filter(client -> clientId.equals(client.getClientId()))
        .filter(client -> client.getRedirectUris().contains(redirectUri))
        .findFirst()
        .map(
            client -> {
              val state = Pkce.randomToken();
              val codeVerifier = Pkce.randomToken();
              pendingAuthorizations.save(
                  session,
                  state,
                  new PendingAuthorization(clientId, redirectUri, codeVerifier, null));
              return new RedirectView(
                  authorizeUrl(client, redirectUri, state)
                      .queryParam("code_challenge", Pkce.challenge(codeVerifier))
                      .queryParam("code_challenge_method", "S256")
                      .encode()
                      .toUriString());
            })
        // The client was removed or changed since the landing page was rendered.
        .orElseGet(() -> new RedirectView("/", true));
  }

  /** The landing page used to live here; redirect so old links and muscle memory keep working. */
  @GetMapping("/demo")
  public RedirectView demo() {
    return new RedirectView("/", true);
  }

  private MvcClient.StartLink startLink(
      OAuth2Client client, String redirectUri, String appCallbackUri) {
    if (redirectUri.equals(appCallbackUri)) {
      val url =
          ServletUriComponentsBuilder.fromCurrentContextPath()
              .path("/demo/start")
              .queryParam("client_id", "{clientId}")
              .encode()
              .buildAndExpand(client.getClientId())
              .toUriString();
      return new MvcClient.StartLink(redirectUri, url, true);
    }
    // This app never sees the response to these flows, so it cannot check the state, and a PKCE
    // challenge would leave the user unable to exchange the code. Hydra still insists on a state.
    val url = authorizeUrl(client, redirectUri, Pkce.randomToken()).encode().toUriString();
    return new MvcClient.StartLink(redirectUri, url, false);
  }

  /** The app's own demo callback page; flows that redirect here complete in the browser. */
  private static String appCallbackUri() {
    return ServletUriComponentsBuilder.fromCurrentContextPath().path("/callback").toUriString();
  }

  private UriComponentsBuilder authorizeUrl(OAuth2Client client, String redirectUri, String state) {
    val scope = client.getScope();
    return UriComponentsBuilder.fromUriString(properties.getPublicBasePath())
        .path("/oauth2/auth")
        .queryParam("client_id", client.getClientId())
        .queryParam("response_type", "code")
        .queryParam("redirect_uri", redirectUri)
        .queryParam("scope", scope == null || scope.isBlank() ? "openid offline_access" : scope)
        .queryParam("state", state);
  }
}
