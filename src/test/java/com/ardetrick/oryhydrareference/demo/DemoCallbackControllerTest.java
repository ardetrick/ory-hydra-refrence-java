package com.ardetrick.oryhydrareference.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import lombok.val;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(DemoCallbackController.class)
@Import(PendingAuthorizationStore.class)
class DemoCallbackControllerTest {

  private static final String UNKNOWN_FLOW = "does not match a flow in progress";

  @Autowired MockMvc mockMvc;
  @Autowired PendingAuthorizationStore store;

  @MockitoBean DemoTokenExchangeService exchangeService;

  MockHttpSession session;
  PendingAuthorization pending =
      new PendingAuthorization("client", "http://localhost/callback", "the-verifier", null);

  @BeforeEach
  void startFlow() {
    session = new MockHttpSession();
    store.save(session, "the-state", pending);
  }

  @Test
  void missingOrUnknownState_isRejected() throws Exception {
    expectUnknownFlow(callback("code", "the-code"));
    expectUnknownFlow(callback("code", "the-code", "state", "other"));
  }

  @Test
  void errorWithUnknownState_isRejectedWithoutShowingTheError() throws Exception {
    expectUnknownFlow(callback("error", "spoofed", "state", "other"))
        .andExpect(content().string(not(containsString("spoofed"))));
  }

  @Test
  void errorWithKnownState_isShownAndEndsTheFlow() throws Exception {
    callback("error", "access_denied", "state", "the-state")
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("access_denied")));

    expectUnknownFlow(callback("code", "the-code", "state", "the-state"));
  }

  @Test
  void reloadWorks_butASecondCodeForTheSameStateIsRejected() throws Exception {
    callback("code", "the-code", "state", "the-state").andExpect(status().isOk());
    callback("code", "the-code", "state", "the-state").andExpect(status().isOk());

    expectUnknownFlow(callback("code", "other-code", "state", "the-state"));
  }

  @Test
  void verifierIsNeverSentToTheBrowser() throws Exception {
    callback("code", "the-code", "state", "the-state")
        .andExpect(content().string(not(containsString("the-verifier"))));
  }

  @Test
  void exchangePostedDirectly_neverReachesHydra() throws Exception {
    expectUnknownFlow(exchange("other"));
    expectUnknownFlow(exchange(null));
    // A flow that was started, but whose callback never arrived, has no code to exchange.
    expectUnknownFlow(exchange("the-state"));

    verifyNoInteractions(exchangeService);
  }

  @Test
  void successfulExchange_usesSessionValuesAndEndsTheFlow() throws Exception {
    when(exchangeService.exchange(any(), any()))
        .thenReturn(new ExchangeResult.TokensIssued("{tokens}", null));
    callback("code", "the-code", "state", "the-state");

    exchange("the-state")
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("Success")));
    expectUnknownFlow(exchange("the-state"));

    verify(exchangeService).exchange(pending.withCode("the-code"), "secret");
  }

  @Test
  void rejectedExchange_showsTheAnswerAndCanBeRetried() throws Exception {
    when(exchangeService.exchange(any(), any()))
        .thenReturn(new ExchangeResult.Failed(401, "invalid_client"))
        .thenReturn(new ExchangeResult.TokensIssued("{tokens}", null));
    callback("code", "the-code", "state", "the-state");

    exchange("the-state")
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("HTTP 401")))
        .andExpect(content().string(containsString("invalid_client")))
        .andExpect(content().string(not(containsString("Success"))));
    exchange("the-state").andExpect(status().isOk());
  }

  @Test
  void unusableAnswerFromHydra_isBadGateway() throws Exception {
    when(exchangeService.exchange(any(), any()))
        .thenReturn(new ExchangeResult.Failed(503, "<html>"))
        .thenReturn(new ExchangeResult.NoResponse());
    callback("code", "the-code", "state", "the-state");

    exchange("the-state")
        .andExpect(status().isBadGateway())
        .andExpect(content().string(containsString("&lt;html&gt;")));
    exchange("the-state")
        .andExpect(status().isBadGateway())
        .andExpect(content().string(containsString("could not be reached")));
  }

  @Test
  void abandonedFlows_areDroppedOldestFirst() {
    for (int i = 0; i < PendingAuthorizationStore.MAX_PER_SESSION; i++) {
      store.save(session, "state-" + i, pending);
    }

    assertThat(store.take(session, "the-state")).isEmpty();
    assertThat(store.take(session, "state-0")).isPresent();
  }

  private ResultActions callback(String... params) throws Exception {
    val request = get("/callback").session(session);
    for (int i = 0; i < params.length; i += 2) {
      request.queryParam(params[i], params[i + 1]);
    }
    return mockMvc.perform(request);
  }

  private ResultActions exchange(String state) throws Exception {
    val request =
        post("/callback/exchange").session(session).with(csrf()).param("clientSecret", "secret");
    return mockMvc.perform(state == null ? request : request.param("state", state));
  }

  private static ResultActions expectUnknownFlow(ResultActions actions) throws Exception {
    return actions
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString(UNKNOWN_FLOW)))
        .andExpect(content().string(not(containsString("id=\"exchange\""))));
  }
}
