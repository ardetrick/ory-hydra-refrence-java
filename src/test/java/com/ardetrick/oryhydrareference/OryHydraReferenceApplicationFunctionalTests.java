package com.ardetrick.oryhydrareference;

import static com.ardetrick.oryhydrareference.ClientCallBackController.CLIENT_CALL_BACK_PATH;
import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.mockito.Mockito.verify;

import com.ardetrick.oryhydrareference.demo.DemoTokenExchangeService;
import com.ardetrick.oryhydrareference.demo.ExchangeResult;
import com.ardetrick.oryhydrareference.demo.PendingAuthorization;
import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import com.ardetrick.oryhydrareference.test.utils.ScreenshotPathProducer;
import com.ardetrick.testcontainers.OryHydraContainer;
import com.auth0.jwt.JWT;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.github.dockerjava.zerodep.shaded.org.apache.hc.core5.net.URIBuilder;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Controller;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.view.RedirectView;
import org.springframework.web.util.UriComponentsBuilder;

@Slf4j
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({
  ClientCallBackController.class,
  ForwardingController.class,
})
@TestPropertySource(properties = {"debug=true"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class OryHydraReferenceApplicationFunctionalTests {

  // Shared between all tests in this class — plain instance fields: under
  // @TestInstance(PER_CLASS) the single test instance lives for the whole class.
  private Playwright playwright;
  private Browser browser;

  @LocalServerPort int springBootAppPort;

  OryHydraContainer oryHydraContainer;

  String clientId;
  String clientSecret;
  String redirectUri;

  @Autowired HydraAdminClient.Properties properties;

  @MockitoBean Consumer<String> queryStringConsumer;

  @Captor
  ArgumentCaptor<String> queryStringConsumerArgumentCaptor = ArgumentCaptor.forClass(String.class);

  @Autowired ForwardingController forwardingController;

  @Autowired DemoTokenExchangeService demoTokenExchangeService;

  // The example pair from RFC 7636 appendix B.
  private static final String RFC_7636_VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
  private static final String RFC_7636_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

  // Lifecycle: the Spring context (and its random-port Tomcat) boots before JUnit creates the
  // test instance; @TestInstance(PER_CLASS) reuses that single instance for the whole class,
  // which is what allows @BeforeAll to be non-static — and therefore able to read the injected
  // @LocalServerPort — while still running exactly once before all tests.
  //
  // Deliberately NOT the idiomatic @Testcontainers/@Container-on-a-static-field pattern: that
  // constructs the container at class-load time, but this container's configuration needs the
  // injected @LocalServerPort, which only exists after the context boots. The alternatives all
  // cost more than they save (a DEFINED_PORT app breaks parallel safety; an instance @Container
  // restarts per test regardless of @TestInstance).
  @BeforeAll
  void startTestEnvironment() {
    playwright = Playwright.create();
    browser = playwright.chromium().launch();

    // One Hydra container serves every test in this class — containers are the expensive
    // resource. Test isolation is preserved by registering a unique OAuth2 client per test
    // instead (see registerTestClient).
    oryHydraContainer =
        OryHydraContainer.builder()
            .urlsLogin("http://localhost:" + springBootAppPort + "/login")
            .urlsConsent("http://localhost:" + springBootAppPort + "/consent")
            .urlsLogout("http://localhost:" + springBootAppPort + "/logout")
            .urlsSelfIssuer(
                "http://localhost:" + springBootAppPort + "/integration-test-public-proxy")
            .build();
    oryHydraContainer.start();

    // Late-bind the two Hydra endpoints now that the mapped ports exist (the circular
    // port dependency: the app and Hydra each need the other's randomized URI). Two consumers,
    // two different endpoints: the app's HydraAdminClient speaks the admin API, while the
    // test's public proxy forwards browsers to the public authorize endpoint.
    properties.setBasePath(oryHydraContainer.adminBaseUriString());
    // The landing page and demo callback build public-endpoint URLs from this property.
    properties.setPublicBasePath(oryHydraContainer.publicBaseUriString());
    forwardingController.hydraPublicBaseUri = oryHydraContainer.publicBaseUriString();
  }

  @AfterAll
  void stopTestEnvironment() {
    playwright.close();
    oryHydraContainer.stop();
  }

  // Every screenshot these tests capture is destined for the docs, so the viewport is pinned —
  // a Playwright upgrade must not resize the images. 640x400 rather than the 1280x720 default
  // because GitHub scales README images down to its ~880px column but never up: captures
  // narrower than the column render 1:1, and the unstyled pages carry less dead space.
  private Page newPage() {
    return browser.newPage(new Browser.NewPageOptions().setViewportSize(576, 520));
  }

  @BeforeEach
  public void registerTestClient() {
    // A unique client per test keeps tests isolated on the shared container: Hydra remembers
    // consent per subject + client, so a shared client would leak remembered consent between
    // tests. Registration is a cheap upserting admin API call via the container.
    clientId = "test-client-" + UUID.randomUUID();
    clientSecret = "client-secret";
    redirectUri = "http://localhost:" + springBootAppPort + CLIENT_CALL_BACK_PATH;
    oryHydraContainer.createOrReplaceClient(
        client ->
            client
                .clientId(clientId)
                .clientSecret(clientSecret)
                .redirectUris(redirectUri)
                .grantTypes("authorization_code", "refresh_token")
                .responseTypes("code", "id_token")
                .scope("openid", "offline_access", "profile")
                .put("client_name", "Demo Client"));
  }

  /**
   * Tests that the .well-known/jwks.json URI is exposed and accessible.
   *
   * @link <a
   *     href="https://www.ory.sh/docs/reference/api#tag/wellknown/operation/discoverJsonWebKeys"/>
   */
  @Test
  void requestToJwksUriReturns200() throws IOException, InterruptedException {
    val request =
        HttpRequest.newBuilder(
                URI.create(oryHydraContainer.publicBaseUriString() + "/.well-known/jwks.json"))
            .build();
    val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(200);
  }

  @Test
  public void loginInvalidCredentials() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder().testName("loginInvalidCredentials").build();

    val page = newPage();
    val initiateFlowUri = getUriToInitiateFlow();

    page.navigate(initiateFlowUri.toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password1");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    assertThat(page.content()).contains("invalid credentials try again");

    // The error page is rendered by the POST itself, so its form needs a working CSRF token too.
    page.locator("input[name=loginPassword]").fill("password");
    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    assertThat(page.url()).contains("/consent");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/login/usernamePassword", "/consent", "/logout", "/callback/exchange"})
  void postWithoutCsrfTokenShowsTheExpiredPage(String path)
      throws IOException, InterruptedException {
    val request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + springBootAppPort + path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
    val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(response.body()).contains("This request has expired");
  }

  private URI getUriToInitiateFlow() {
    try {
      return new URIBuilder(oryHydraContainer.publicBaseUriString() + "/oauth2/auth")
          .addParameter("response_type", "code")
          .addParameter("client_id", clientId)
          .addParameter("redirect_uri", redirectUri)
          .addParameter("scope", "openid offline_access profile")
          .addParameter("state", "12345678901234567890")
          .build();
    } catch (URISyntaxException e) {
      throw new RuntimeException(e);
    }
  }

  @Test
  public void completeFullOAuthFlowUsingUIToLogin() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder().testName("completeFullOAuthFlowUsingUIToLogin").build();

    val page = newPage();

    val uri = getUriToInitiateFlow();

    page.navigate(uri.toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    page.locator("input[id=accept]").click();

    page.waitForLoadState();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-submit"));

    val code = getCodeFromCallbackCaptor();
    val token = exchangeCode(code);

    assertThat(token.accessToken()).isNotBlank();
    assertThat(token.refreshToken()).isNotBlank();
    assertThat(token.idToken()).isNotBlank();

    val decodedJWT = JWT.decode(token.idToken());
    assertThat(decodedJWT.getSubject()).isEqualTo("foo@bar.com");
    assertThat(decodedJWT.getClaim("exampleCustomClaimKey").asString())
        .isNotNull()
        .isEqualTo("example custom claim value");
  }

  @Test
  public void completeFlowWithPartialScopeSelection() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder().testName("completeFlowWithPartialScopeSelection").build();

    val page = newPage();

    val uri = getUriToInitiateFlow();

    page.navigate(uri.toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    page.locator("input[id=scopes-profile]").uncheck();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-uncheck-scope"));

    page.locator("input[id=accept]").click();

    page.waitForLoadState();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-submit"));

    val code = getCodeFromCallbackCaptor();
    val token = exchangeCode(code);

    assertThat(token.accessToken()).isNotBlank();
    assertThat(token.refreshToken()).isNotBlank();
    assertThat(token.idToken()).isNotBlank();
    assertThat(token.scope()).doesNotContain("profile");
  }

  private CodeExchangeResponse exchangeCode(String code) {
    val codeExchangeResponse = postCode(code);

    assertThat(codeExchangeResponse.statusCode()).isEqualTo(200);

    try {
      return new ObjectMapper().readValue(codeExchangeResponse.body(), CodeExchangeResponse.class);
    } catch (JsonProcessingException e) {
      throw new RuntimeException(e);
    }
  }

  private HttpResponse<String> postCode(String code) {
    val encodedParams =
        Map.of(
                "client_id", clientId,
                "code", code,
                "grant_type", "authorization_code",
                "redirect_uri", redirectUri)
            .entrySet()
            .stream()
            .map(
                entry ->
                    String.join(
                        "=",
                        URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8),
                        URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8)))
            .collect(Collectors.joining("&"));

    val request =
        HttpRequest.newBuilder()
            .uri(URI.create(oryHydraContainer.publicBaseUriString() + "/oauth2/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header(
                "authorization",
                "Basic "
                    + Base64.getEncoder()
                        .encodeToString((clientId + ":" + clientSecret).getBytes()))
            .POST(HttpRequest.BodyPublishers.ofString(encodedParams))
            .build();

    try {
      return HttpClient.newBuilder().build().send(request, HttpResponse.BodyHandlers.ofString());
    } catch (IOException | InterruptedException e) {
      throw new RuntimeException(e);
    }
  }

  @Test
  public void skipConsentScreenOnSecondLoginWhenRememberMeIsUsed() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder()
            .testName("skipConsentScreenOnSecondLoginWhenRememberMeIsUsed")
            .build();
    val page = newPage();

    val uri = getUriToInitiateFlow();

    page.navigate(uri.toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    page.locator("input[id=accept]").click();

    page.waitForLoadState();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-submit"));

    val code = getCodeFromCallbackCaptor();
    exchangeCode(code);

    page.navigate(getUriToInitiateFlow().toString());
    page.screenshot(
        screenshotPathProducer.screenshotOptionsForStepName("initial-load-second-time"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();

    page.screenshot(
        screenshotPathProducer.screenshotOptionsForStepName("after-login-submit-second-time"));

    // Consent screen is skipped
    assertThat(page.url()).contains("/client/callback?code=");
  }

  private String getCallbackQueryString() {
    verify(queryStringConsumer).accept(queryStringConsumerArgumentCaptor.capture());
    return queryStringConsumerArgumentCaptor.getValue();
  }

  private String getCodeFromCallbackCaptor() {
    return Arrays.stream(getCallbackQueryString().split("&"))
        .filter(queryStringParam -> queryStringParam.startsWith("code="))
        .findFirst()
        .map(queryStringParam -> queryStringParam.replace("code=", ""))
        .orElseThrow();
  }

  @Test
  public void doNotSkipConsentScreenOnSecondLoginWhenRememberMeIsFalse() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder()
            .testName("doNotSkipConsentScreenOnSecondLoginWhenRememberMeIsFalse")
            .build();

    val page = newPage();

    val uri = getUriToInitiateFlow();

    page.navigate(uri.toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    page.locator("input[id=remember]").uncheck();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-uncheck"));

    page.locator("input[id=accept]").click();

    page.waitForLoadState();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-submit"));

    val code = getCodeFromCallbackCaptor();
    exchangeCode(code);

    page.navigate(getUriToInitiateFlow().toString());
    page.screenshot(
        screenshotPathProducer.screenshotOptionsForStepName("initial-load-second-time"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();

    page.screenshot(
        screenshotPathProducer.screenshotOptionsForStepName("after-login-submit-second-time"));

    // Consent screen is not skipped
    assertThat(page.url()).contains("/consent");
  }

  @Test
  public void denyConsentRedirectsToClientWithAccessDeniedError() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder()
            .testName("denyConsentRedirectsToClientWithAccessDeniedError")
            .build();

    val page = newPage();

    page.navigate(getUriToInitiateFlow().toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");

    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    page.locator("input[id=reject]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-deny"));

    // The browser lands on the client's callback carrying a real OAuth error instead of a code.
    assertThat(page.url()).contains("/client/callback?error=access_denied");

    val queryString = getCallbackQueryString();
    assertThat(queryString).contains("error=access_denied");
    assertThat(queryString).doesNotContain("code=");
  }

  @Test
  public void allowingAccessWithNoScopesCheckedRedirectsToClientWithAccessDeniedError() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder()
            .testName("allowingAccessWithNoScopesCheckedRedirectsToClientWithAccessDeniedError")
            .build();

    val page = newPage();

    page.navigate(getUriToInitiateFlow().toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");
    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    page.locator("input[id=scopes-openid]").uncheck();
    page.locator("input[id=scopes-offline_access]").uncheck();
    page.locator("input[id=scopes-profile]").uncheck();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-uncheck-scopes"));

    page.locator("input[id=accept]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-submit"));

    val queryString = getCallbackQueryString();
    assertThat(queryString).contains("error=access_denied");
    assertThat(queryString).doesNotContain("code=");
  }

  @Test
  public void skipLoginScreenOnSecondFlowWhenLoginRememberMeIsUsed() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder()
            .testName("skipLoginScreenOnSecondFlowWhenLoginRememberMeIsUsed")
            .build();

    val page = newPage();

    page.navigate(getUriToInitiateFlow().toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");
    page.locator("input[id=remember]").check();

    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-check-remember"));

    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    // Uncheck the consent-side remember so the second flow isolates the login skip: consent must
    // be asked again, proving the login screen alone was skipped.
    page.locator("input[id=remember]").uncheck();

    page.locator("input[id=accept]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-submit"));

    val code = getCodeFromCallbackCaptor();
    exchangeCode(code);

    page.navigate(getUriToInitiateFlow().toString());

    page.waitForLoadState();
    page.screenshot(
        screenshotPathProducer.screenshotOptionsForStepName("initial-load-second-time"));

    // The login screen is skipped — no credentials were entered this time — but the consent
    // screen still appears because its remember was unchecked.
    assertThat(page.url()).contains("/consent");
  }

  @Test
  public void logoutEndsTheRememberedLoginSession() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder().testName("logoutEndsTheRememberedLoginSession").build();

    val page = newPage();

    // First flow: log in with remember-me so a durable login session exists.
    completeFullFlowWithLoginRemember(page, screenshotPathProducer);

    // Second flow: no credentials needed — proof the session is live before logging out.
    page.navigate(getUriToInitiateFlow().toString());
    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("second-flow-skips-login"));
    assertThat(page.url()).doesNotContain("/login");

    // RP-initiated logout: Hydra redirects to this app's logout endpoint with a challenge.
    page.navigate(oryHydraContainer.publicBaseUriString() + "/oauth2/sessions/logout");
    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("logout-confirmation"));
    assertThat(page.url()).contains("/logout?logout_challenge=");

    page.locator("input[id=confirm]").click();
    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-logout-confirm"));
    assertThat(page.url()).contains("/oauth2/fallbacks/logout");

    // Third flow: the session is gone, so the login screen is back.
    page.navigate(getUriToInitiateFlow().toString());
    page.waitForLoadState();
    page.screenshot(
        screenshotPathProducer.screenshotOptionsForStepName("flow-after-logout-requires-login"));
    assertThat(page.url()).contains("/login");
  }

  @Test
  public void cancellingLogoutKeepsTheSessionAlive() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder().testName("cancellingLogoutKeepsTheSessionAlive").build();

    val page = newPage();

    completeFullFlowWithLoginRemember(page, screenshotPathProducer);

    page.navigate(oryHydraContainer.publicBaseUriString() + "/oauth2/sessions/logout");
    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("logout-confirmation"));

    page.locator("input[id=cancel]").click();
    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-logout-cancel"));

    // The session survives a cancelled logout: the next flow still skips the login screen.
    page.navigate(getUriToInitiateFlow().toString());
    page.waitForLoadState();
    page.screenshot(
        screenshotPathProducer.screenshotOptionsForStepName("flow-after-cancel-skips-login"));
    assertThat(page.url()).doesNotContain("/login");
  }

  @Test
  public void quickStartFromLandingPageExchangesTokensInBrowser() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder()
            .testName("quickStartFromLandingPageExchangesTokensInBrowser")
            .build();

    registerClientForAppCallback();

    val page = newPage();

    page.navigate("http://localhost:" + springBootAppPort + "/");
    page.locator("a[data-testid='start-" + clientId + "']").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("login"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");
    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("consent"));
    page.locator("input[id=accept]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("callback-page"));
    assertThat(page.url()).contains("/callback?code=");

    submitExchange(page, clientSecret);

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("tokens"));
    assertThat(page.content()).contains("access_token");
    assertThat(page.content()).contains("exampleCustomClaimKey");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/login?login_challenge=unknown",
        "/login?login_challenge=",
        "/consent?consent_challenge=unknown",
        "/consent?consent_challenge=",
        "/logout?logout_challenge=unknown",
        "/logout?logout_challenge=",
      })
  public void openingAStaleLinkShowsTheExpiredPage(String path) {
    val page = newPage();

    val response = page.navigate("http://localhost:" + springBootAppPort + path);

    assertThat(response.status()).isEqualTo(410);
    assertThat(page.content()).contains("This request has expired");
  }

  @ParameterizedTest
  @CsvSource({
    "/login/usernamePassword, loginChallenge=unknown&loginEmail=foo@bar.com&loginPassword=password",
    "/consent, consentChallenge=unknown&scopes=openid",
    "/consent, consentChallenge=unknown&deny=Deny",
    "/logout, logoutChallenge=unknown",
    "/logout, logoutChallenge=unknown&cancel=Cancel",
  })
  public void submittingAStaleFormShowsTheExpiredPage(String path, String form)
      throws IOException, InterruptedException {
    val appUri = "http://localhost:" + springBootAppPort;
    val client =
        HttpClient.newBuilder()
            .cookieHandler(new CookieManager())
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    // A real login page supplies the session cookie and CSRF token that the POST needs to reach the
    // controller.
    val formPage =
        client
            .send(
                HttpRequest.newBuilder(getUriToInitiateFlow()).build(),
                HttpResponse.BodyHandlers.ofString())
            .body();
    val csrfInput = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(formPage);
    assertThat(csrfInput.find()).isTrue();
    val csrfToken = URLEncoder.encode(csrfInput.group(1), StandardCharsets.UTF_8);

    val request =
        HttpRequest.newBuilder(URI.create(appUri + path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form + "&_csrf=" + csrfToken))
            .build();
    val response = client.send(request, HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(410);
    assertThat(response.body()).contains("This request has expired");
  }

  @Test
  public void reopeningACompletedLogoutFollowsHydrasRedirect() {
    val screenshotPathProducer =
        ScreenshotPathProducer.builder()
            .testName("reopeningACompletedLogoutFollowsHydrasRedirect")
            .build();

    val page = newPage();
    completeFullFlowWithLoginRemember(page, screenshotPathProducer);

    page.navigate(oryHydraContainer.publicBaseUriString() + "/oauth2/sessions/logout");
    page.waitForLoadState();
    val logoutPageUrl = page.url();
    assertThat(logoutPageUrl).contains("/logout?logout_challenge=");

    page.locator("input[id=confirm]").click();
    page.waitForLoadState();

    // Hydra answers 410 with a redirect_to relative to its own origin. Followed correctly it ends
    // where the original logout did; resolved against this app it would be a 404.
    page.navigate(logoutPageUrl);
    page.waitForLoadState();
    assertThat(page.url()).contains("/oauth2/fallbacks/logout");
  }

  @Test
  public void wrongSecretShowsFailureAndCanBeCorrected() {
    registerClientForAppCallback();
    val page = newPage();
    completeFlowToAppCallback(page);

    submitExchange(page, "wrong-secret");
    assertThat(page.content()).contains("Token Exchange Failed");
    assertThat(page.content()).contains("HTTP 401");
    assertThat(page.content()).contains("invalid_client");
    assertThat(page.content()).doesNotContain("Success");

    page.goBack();
    submitExchange(page, clientSecret);
    assertThat(page.content()).contains("access_token");

    // The flow is finished, so its callback page cannot be used again.
    val response = page.goBack();
    assertThat(response.status()).isEqualTo(400);
    assertThat(page.content()).contains("does not match a flow in progress");
  }

  // Two different clients, because Hydra itself allows only one login at a time per client and
  // browser: starting a second one replaces its CSRF cookie and the first fails.
  @Test
  public void overlappingFlowsInTwoTabsDoNotInterfere() {
    val browserContext = browser.newContext();
    val firstTab = browserContext.newPage();
    val secondTab = browserContext.newPage();

    registerClientForAppCallback();
    startFlow(firstTab);
    clientId = "test-client-" + UUID.randomUUID();
    registerClientForAppCallback();
    completeFlowToAppCallback(secondTab);
    logInAndConsent(firstTab);

    submitExchange(firstTab, clientSecret);
    assertThat(firstTab.content()).contains("access_token");
    submitExchange(secondTab, clientSecret);
    assertThat(secondTab.content()).contains("access_token");
  }

  @Test
  public void twoFinishedFlowsForOneClientCanBeExchangedInAnyOrder() {
    registerClientForAppCallback();
    val browserContext = browser.newContext();
    val firstTab = browserContext.newPage();
    val secondTab = browserContext.newPage();
    completeFlowToAppCallback(firstTab);
    completeFlowToAppCallback(secondTab);

    submitExchange(secondTab, clientSecret);
    assertThat(secondTab.content()).contains("access_token");
    submitExchange(firstTab, clientSecret);
    assertThat(firstTab.content()).contains("access_token");
  }

  @Test
  public void linkToRedirectUriServedElsewhereGoesStraightToHydraWithoutPkce() {
    // The default test client redirects to ClientCallBackController, not the app's own callback.
    val page = newPage();
    val landingPage = "http://localhost:" + springBootAppPort + "/";
    page.navigate(landingPage);

    val link = page.locator("a[href*='client_id=" + clientId + "']").getAttribute("href");
    assertThat(link).startsWith(oryHydraContainer.publicBaseUriString() + "/oauth2/auth?");
    assertThat(link).contains("state=");
    assertThat(link).doesNotContain("code_challenge");

    // The start endpoint only starts flows this app can finish.
    page.navigate(landingPage + "demo/start?client_id=" + clientId);
    assertThat(page.url()).isEqualTo(landingPage);
  }

  @Test
  public void callbackFromAnotherBrowserIsRejected() {
    registerClientForAppCallback();
    val attacker = newPage();
    completeFlowToAppCallback(attacker);

    // newPage() opens a separate browser context, so the victim has a different session.
    val victim = newPage();
    val response = victim.navigate(attacker.url());

    assertThat(response.status()).isEqualTo(400);
    assertThat(victim.locator("#exchange").count()).isEqualTo(0);
  }

  @Test
  public void deniedConsentIsShownOnAppCallback() {
    registerClientForAppCallback();
    val page = newPage();
    startFlow(page);
    page.locator("input[name=submit]").click();
    page.locator("input[id=reject]").click();
    page.waitForURL("**/callback?error=**");

    assertThat(page.content()).contains("access_denied");
  }

  /** The code alone must not be enough: it is useless without the verifier in the session. */
  @Test
  public void hydraRejectsCodeFromDemoFlowWithoutVerifier() {
    registerClientForAppCallback();
    val page = newPage();
    completeFlowToAppCallback(page);
    val code =
        UriComponentsBuilder.fromUriString(page.url()).build().getQueryParams().getFirst("code");

    redirectUri = appCallbackUri();
    val response = postCode(code);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains("invalid_grant");
  }

  @Test
  public void hydraRejectsWrongVerifier() {
    val code = codeForChallenge(RFC_7636_CHALLENGE);

    assertInvalidGrant(exchangeThroughApp(code, "wrong-verifier-wrong-verifier-wrong-verifier"));
  }

  @Test
  public void hydraRejectsReusedCode() {
    val code = codeForChallenge(RFC_7636_CHALLENGE);

    assertThat(exchangeThroughApp(code, RFC_7636_VERIFIER))
        .isInstanceOf(ExchangeResult.TokensIssued.class);
    assertInvalidGrant(exchangeThroughApp(code, RFC_7636_VERIFIER));
  }

  private String codeForChallenge(String challenge) {
    val page = newPage();
    page.navigate(
        getUriToInitiateFlow() + "&code_challenge=" + challenge + "&code_challenge_method=S256");
    page.locator("input[name=submit]").click();
    page.locator("input[id=accept]").click();
    page.waitForURL("**/client/callback?code=**");
    return getCodeFromCallbackCaptor();
  }

  private ExchangeResult exchangeThroughApp(String code, String codeVerifier) {
    return demoTokenExchangeService.exchange(
        new PendingAuthorization(clientId, redirectUri, codeVerifier, code), clientSecret);
  }

  private static void assertInvalidGrant(ExchangeResult result) {
    assertThat(result).isInstanceOf(ExchangeResult.Failed.class);
    val failed = (ExchangeResult.Failed) result;
    assertThat(failed.httpStatus()).isEqualTo(400);
    assertThat(failed.body()).contains("invalid_grant");
  }

  private String appCallbackUri() {
    return "http://localhost:" + springBootAppPort + "/callback";
  }

  /**
   * Re-registers this test's client to redirect to the app's own demo callback page, the
   * configuration the landing page's quick start is built around.
   */
  private void registerClientForAppCallback() {
    oryHydraContainer.createOrReplaceClient(
        client ->
            client
                .clientId(clientId)
                .clientSecret(clientSecret)
                .redirectUris(appCallbackUri())
                .grantTypes("authorization_code", "refresh_token")
                .responseTypes("code", "id_token")
                .scope("openid", "offline_access", "profile")
                .put("client_name", "Demo Client"));
  }

  private void startFlow(Page page) {
    page.navigate("http://localhost:" + springBootAppPort + "/");
    page.locator("a[data-testid='start-" + clientId + "']").click();
    page.waitForURL("**/login?**");
  }

  private void logInAndConsent(Page page) {
    page.locator("input[name=submit]").click();
    page.waitForURL(url -> url.contains("/consent?") || url.contains("/callback?"));
    // Consent is remembered per client, so a second flow in the same test skips it.
    if (page.url().contains("/consent?")) {
      page.locator("input[id=accept]").click();
    }
    page.waitForURL("**/callback?code=**");
  }

  private void completeFlowToAppCallback(Page page) {
    startFlow(page);
    logInAndConsent(page);
  }

  // The secret is tucked behind a disclosure and pre-filled for the seeded demo client; the
  // tests' clients have a different one, so expand the section and overwrite it.
  private void submitExchange(Page page, String secret) {
    page.locator("summary:has-text('Client credentials')").click();
    page.locator("input[id=clientSecret]").fill(secret);
    page.locator("input[id=exchange]").click();
    page.waitForURL("**/callback/exchange");
  }

  /**
   * Runs one full authorization-code flow with login remember-me checked, ending at the client
   * callback with the code exchanged.
   */
  private void completeFullFlowWithLoginRemember(
      Page page, ScreenshotPathProducer screenshotPathProducer) {
    page.navigate(getUriToInitiateFlow().toString());
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("initial-load"));

    page.locator("input[name=loginEmail]").fill("foo@bar.com");
    page.locator("input[name=loginPassword]").fill("password");
    page.locator("input[id=remember]").check();

    page.locator("input[name=submit]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-login-submit"));

    page.locator("input[id=accept]").click();

    page.waitForLoadState();
    page.screenshot(screenshotPathProducer.screenshotOptionsForStepName("after-consent-submit"));

    val code = getCodeFromCallbackCaptor();
    exchangeCode(code);
  }
}

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record CodeExchangeResponse(
    @JsonProperty("access_token") String accessToken,
    @JsonProperty("expires_in") long expiresIn,
    @JsonProperty("id_token") String idToken,
    @JsonProperty("refresh_token") String refreshToken,
    @JsonProperty("scope") String scope,
    @JsonProperty("token_type") String tokenType) {}

/**
 * A controller that exposes an endpoint which acts as a proxy to the oauth server. This proxy is
 * used to break the unfortunate circular dependency between Hydra and the reference app. They each
 * need to know about each other at startup, but within the context of testing both are using random
 * ports, so it is impossible for each to know about each other until after the ports have been
 * assigned. By using this proxy the cycle is broken. The reference
 */
@TestComponent
@Controller
@RequestMapping("/integration-test-public-proxy")
class ForwardingController {

  // Set by the test once Hydra's mapped public port is known; the proxy forwards browsers to
  // Hydra's public authorize endpoint (the admin base in HydraAdminClient.Properties is a
  // different endpoint for a different consumer).
  String hydraPublicBaseUri;

  @GetMapping("oauth2/auth")
  public RedirectView oauth2Auth() {
    val redirectView = new RedirectView(hydraPublicBaseUri + "/oauth2/auth");
    redirectView.setPropagateQueryParams(true);
    return redirectView;
  }

  // The logout accept's redirect_to (carrying the logout_verifier) and the post-logout
  // fallback are both issuer-based URLs, so they arrive here and forward to Hydra like
  // the authorize endpoint above.
  @GetMapping("oauth2/sessions/logout")
  public RedirectView oauth2SessionsLogout() {
    val redirectView = new RedirectView(hydraPublicBaseUri + "/oauth2/sessions/logout");
    redirectView.setPropagateQueryParams(true);
    return redirectView;
  }

  @GetMapping("oauth2/fallbacks/logout")
  public RedirectView oauth2FallbacksLogout() {
    val redirectView = new RedirectView(hydraPublicBaseUri + "/oauth2/fallbacks/logout");
    redirectView.setPropagateQueryParams(true);
    return redirectView;
  }

  @GetMapping("oauth2/fallbacks/error")
  public String oauth2FallbacksError(HttpServletRequest request) {
    return null;
  }
}

/**
 * A controller that mocks a client call back. Upon receiving a request it invokes a consumer,
 * providing a hook for tests to 1) assert that the callback was made and 2) use an argument captor
 * to access the query string. This makes it possible for a test to then parse the query string to
 * get the "code" parameter and exchange it with the auth server for the token response.
 *
 * <p>An alternative approach would be to start an entirely separate app but that seemed like more
 * hassle than is worth it.
 */
@TestComponent
@RestController
@RequestMapping(CLIENT_CALL_BACK_PATH)
class ClientCallBackController {

  public static final String CLIENT_CALL_BACK_PATH = "/client/callback";

  @Autowired Consumer<String> queryStringConsumer;

  @GetMapping
  public String oauth2Auth(HttpServletRequest request) {
    queryStringConsumer.accept(request.getQueryString());

    return "call back received: " + request.getQueryString();
  }
}
