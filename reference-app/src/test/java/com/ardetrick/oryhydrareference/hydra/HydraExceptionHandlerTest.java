package com.ardetrick.oryhydrareference.hydra;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ardetrick.oryhydrareference.consent.ConsentController;
import com.ardetrick.oryhydrareference.consent.ConsentService;
import com.ardetrick.oryhydrareference.login.LoginController;
import com.ardetrick.oryhydrareference.login.LoginService;
import com.ardetrick.oryhydrareference.logout.LogoutController;
import com.ardetrick.oryhydrareference.logout.LogoutService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest({LoginController.class, ConsentController.class, LogoutController.class})
class HydraExceptionHandlerTest {

  @Autowired MockMvc mockMvc;

  @MockitoBean LoginService loginService;
  @MockitoBean ConsentService consentService;
  @MockitoBean LogoutService logoutService;
  @MockitoBean SecurityFilterChain securityFilterChain;

  private void failWith(RuntimeException e) {
    when(loginService.processInitialLoginRequest(any())).thenThrow(e);
    when(consentService.processInitialConsentRequest(any())).thenThrow(e);
    when(logoutService.processInitialLogoutRequest(any())).thenThrow(e);
  }

  @ParameterizedTest
  @ValueSource(strings = {"login", "consent", "logout"})
  void staleRequestShowsTheExpiredPage(String flow) throws Exception {
    failWith(new StaleHydraRequestException("stale", null));

    mockMvc
        .perform(get("/" + flow).queryParam(flow + "_challenge", "x"))
        .andExpect(status().isGone())
        .andExpect(content().string(containsString("This request has expired")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"login", "consent", "logout"})
  void outageShowsItsOwnPage(String flow) throws Exception {
    failWith(new HydraUnavailableException("down", null));

    mockMvc
        .perform(get("/" + flow).queryParam(flow + "_challenge", "x"))
        .andExpect(status().isBadGateway())
        .andExpect(content().string(containsString("Something went wrong on our side")))
        .andExpect(content().string(not(containsString("expired"))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"login", "consent", "logout"})
  void handledRequestFollowsHydrasRedirect(String flow) throws Exception {
    failWith(new HydraRequestAlreadyHandledException("http://hydra.example/next?a=b", null));

    mockMvc
        .perform(get("/" + flow).queryParam(flow + "_challenge", "x"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("http://hydra.example/next?a=b"));
  }
}
