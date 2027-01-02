package com.ardetrick.oryhydrareference.demo;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(DemoCallbackController.class)
class DemoCallbackControllerTest {

  @Autowired MockMvc mockMvc;

  @MockitoBean DemoTokenExchangeService exchangeService;

  @Test
  void successfulExchange_showsTokens() throws Exception {
    exchange(new ExchangeResult.TokensIssued("{tokens}", null))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("Success")));
  }

  @Test
  void rejectedExchange_showsTheAnswer() throws Exception {
    exchange(new ExchangeResult.Failed(401, "invalid_client"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("HTTP 401")))
        .andExpect(content().string(containsString("invalid_client")))
        .andExpect(content().string(not(containsString("Success"))));
  }

  @Test
  void unusableAnswerFromHydra_isBadGateway() throws Exception {
    exchange(new ExchangeResult.Failed(503, "<html>"))
        .andExpect(status().isBadGateway())
        .andExpect(content().string(containsString("&lt;html&gt;")));
    exchange(new ExchangeResult.NoResponse())
        .andExpect(status().isBadGateway())
        .andExpect(content().string(containsString("could not be reached")));
  }

  private ResultActions exchange(ExchangeResult result) throws Exception {
    when(exchangeService.exchange(any())).thenReturn(result);
    return mockMvc.perform(
        post("/callback/exchange")
            .with(csrf())
            .param("code", "the-code")
            .param("redirectUri", "http://localhost/callback")
            .param("clientId", "client")
            .param("clientSecret", "secret"));
  }
}
