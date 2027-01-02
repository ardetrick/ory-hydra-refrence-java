package com.ardetrick.oryhydrareference.hydra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Covers how failed Hydra calls are classified. The stub replays response bodies recorded from
 * Hydra v25.4.0 and v26.2.0, since a healthy container cannot produce outages on demand.
 */
class HydraAdminClientTest {

  static final String EXPIRED =
      """
      {"error":"request_unauthorized","error_description":"The request could not be authorized. \
      The login request has expired, please try again."}""";
  static final String NOT_FOUND =
      """
      {"error":"Not Found","error_description":"Unable to locate the requested resource"}""";

  HttpServer hydra;
  HydraAdminClient client;
  volatile int status;
  volatile String body;
  final Set<InetSocketAddress> connections = ConcurrentHashMap.newKeySet();

  @BeforeEach
  void startStub() throws IOException {
    hydra = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    hydra.createContext(
        "/",
        exchange -> {
          connections.add(exchange.getRemoteAddress());
          exchange.getRequestBody().readAllBytes();
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    hydra.start();

    var properties = new HydraAdminClient.Properties();
    properties.setBasePath("http://localhost:" + hydra.getAddress().getPort());
    properties.setPublicBasePath("http://hydra.example");
    client = new HydraAdminClient(properties);
  }

  @AfterEach
  void stopStub() {
    hydra.stop(0);
  }

  static Stream<Named<Consumer<HydraAdminClient>>> calls() {
    return Stream.of(
        Named.of("get login", c -> c.getLoginRequest("x")),
        Named.of(
            "accept login",
            c ->
                c.acceptLoginRequest(
                    AcceptLoginRequest.builder().loginChallenge("x").subject("s").build())),
        Named.of("get consent", c -> c.getConsentRequest("x")),
        Named.of(
            "accept consent",
            c ->
                c.acceptConsentRequest(
                    AcceptConsentRequest.builder()
                        .consentChallenge("x")
                        .scopes(List.of("openid"))
                        .build())),
        Named.of(
            "reject consent",
            c ->
                c.rejectConsentRequest(
                    RejectConsentRequest.builder()
                        .consentChallenge("x")
                        .error("access_denied")
                        .build())),
        Named.of("get logout", c -> c.getLogoutRequest("x")),
        Named.of("accept logout", c -> c.acceptLogoutRequest("x")),
        Named.of("reject logout", c -> c.rejectLogoutRequest("x")));
  }

  private void respondWith(int status, String body) {
    this.status = status;
    this.body = body;
  }

  @ParameterizedTest
  @MethodSource("calls")
  void expiredAndUnknownChallengesAreStale(Consumer<HydraAdminClient> call) {
    respondWith(401, EXPIRED);
    assertThatThrownBy(() -> call.accept(client)).isInstanceOf(StaleHydraRequestException.class);

    respondWith(404, NOT_FOUND);
    assertThatThrownBy(() -> call.accept(client)).isInstanceOf(StaleHydraRequestException.class);
  }

  @ParameterizedTest
  @MethodSource("calls")
  void hydraFailuresAreOutages(Consumer<HydraAdminClient> call) {
    respondWith(500, "{\"error\":\"error\",\"error_description\":\"The error is unrecognizable\"}");
    assertThatThrownBy(() -> call.accept(client)).isInstanceOf(HydraUnavailableException.class);

    respondWith(503, "upstream down");
    assertThatThrownBy(() -> call.accept(client)).isInstanceOf(HydraUnavailableException.class);

    hydra.stop(0);
    assertThatThrownBy(() -> call.accept(client)).isInstanceOf(HydraUnavailableException.class);
  }

  @Test
  void failingToListClientsIsAnOutageOnlyWhenHydraFails() {
    respondWith(500, "{\"error\":\"error\"}");
    assertThatThrownBy(() -> client.listOAuth2Clients())
        .isInstanceOf(HydraUnavailableException.class);

    // There is no challenge here that could be stale.
    respondWith(404, NOT_FOUND);
    assertThatThrownBy(() -> client.listOAuth2Clients())
        .isExactlyInstanceOf(RuntimeException.class);

    hydra.stop(0);
    assertThatThrownBy(() -> client.listOAuth2Clients())
        .isInstanceOf(HydraUnavailableException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/oauth2/sessions/logout?state=a",
        "http://hydra.example/oauth2/sessions/logout?state=a"
      })
  void handledRequestsCarryAnAbsoluteRedirect(String redirectTo) {
    respondWith(410, "{\"redirect_to\":\"" + redirectTo + "\"}");

    assertThatThrownBy(() -> client.getLogoutRequest("x"))
        .isInstanceOfSatisfying(
            HydraRequestAlreadyHandledException.class,
            e ->
                assertThat(e.getRedirectTo())
                    .isEqualTo("http://hydra.example/oauth2/sessions/logout?state=a"));
  }

  @Test
  void handledRequestWithoutARedirectIsStale() {
    respondWith(410, "{}");

    assertThatThrownBy(() -> client.getLogoutRequest("x"))
        .isInstanceOf(StaleHydraRequestException.class);
  }

  // A rejected gateway credential, a wrong base path, and a malformed accept body are faults of
  // this deployment. Showing them as expired links would hide them.
  @Test
  void misconfigurationIsNotMistakenForAStaleRequest() {
    respondWith(401, "{\"error\":{\"code\":401,\"status\":\"Unauthorized\"}}");
    assertThatThrownBy(() -> client.getLoginRequest("x"))
        .isExactlyInstanceOf(RuntimeException.class);

    respondWith(404, "404 page not found");
    assertThatThrownBy(() -> client.getLoginRequest("x"))
        .isExactlyInstanceOf(RuntimeException.class);

    respondWith(400, "{\"error\":\"invalid_request\",\"error_description\":\"malformed\"}");
    assertThatThrownBy(() -> client.getLoginRequest("x"))
        .isExactlyInstanceOf(RuntimeException.class);
  }

  @Test
  void callsReuseOneConnection() {
    respondWith(200, "[]");

    client.listOAuth2Clients();
    client.listOAuth2Clients();
    client.listOAuth2Clients();

    assertThat(connections).hasSize(1);
  }
}
