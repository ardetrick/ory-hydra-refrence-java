package com.ardetrick.oryhydrareference.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import lombok.val;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Covers answers a healthy Hydra does not give; the functional tests cover the real ones. */
class DemoTokenExchangeServiceTest {

  HttpServer server;
  DemoTokenExchangeService service;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.start();
    val properties = new HydraAdminClient.Properties();
    properties.setPublicBasePath("http://localhost:" + server.getAddress().getPort());
    service = new DemoTokenExchangeService(properties);
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void nonJsonErrorBody_isReturnedAsIs() {
    respondWith(502, "<html>Bad Gateway</html>");

    assertThat(exchange()).isEqualTo(new ExchangeResult.Failed(502, "<html>Bad Gateway</html>"));
  }

  @Test
  void emptyErrorBody_isAFailure() {
    respondWith(503, "");

    assertThat(exchange()).isEqualTo(new ExchangeResult.Failed(503, ""));
  }

  @Test
  void okWithoutAccessToken_isAFailure() {
    respondWith(200, "{}");

    assertThat(exchange()).isInstanceOf(ExchangeResult.Failed.class);
  }

  @Test
  void unreachable_isNoResponse() {
    server.stop(0);

    assertThat(exchange()).isEqualTo(new ExchangeResult.NoResponse());
  }

  private ExchangeResult exchange() {
    return service.exchange(
        new PendingAuthorization("client", "http://localhost/callback", "verifier", "code"),
        "secret");
  }

  private void respondWith(int status, String body) {
    server.createContext(
        "/oauth2/token",
        httpExchange -> {
          val bytes = body.getBytes(StandardCharsets.UTF_8);
          httpExchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
          httpExchange.getResponseBody().write(bytes);
          httpExchange.close();
        });
  }
}
