package com.ardetrick.oryhydrareference.demo;

import jakarta.servlet.http.HttpSession;
import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.val;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/**
 * A demo-only OAuth2 client callback. In a real deployment the callback belongs to the client
 * application, not the login/consent provider — this page exists so the demo flow can complete in
 * the browser: it shows the authorization code (or error) Hydra redirected back with and exchanges
 * the code for tokens at the click of a button.
 */
@RequiredArgsConstructor
@Controller
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DemoCallbackController {

  @NonNull DemoTokenExchangeService demoTokenExchangeService;
  @NonNull PendingAuthorizationStore pendingAuthorizations;

  @GetMapping("/callback")
  public ModelAndView callback(
      @RequestParam(required = false) String state,
      @RequestParam(required = false) String code,
      @RequestParam(required = false) String error,
      @RequestParam(name = "error_description", required = false) String errorDescription,
      HttpSession session) {
    // Check state before anything else, errors included: without a match, nothing in this request
    // can be assumed to come from a flow this browser started.
    if (error != null) {
      return pendingAuthorizations
          .take(session, state)
          .map(
              pending ->
                  new ModelAndView("callback")
                      .addObject("error", error)
                      .addObject("errorDescription", errorDescription))
          .orElseGet(DemoCallbackController::unknownFlow);
    }
    if (code == null) {
      return unknownFlow();
    }
    return pendingAuthorizations
        .acceptCode(session, state, code)
        .map(
            pending ->
                new ModelAndView("callback")
                    .addObject("state", state)
                    .addObject("code", pending.code())
                    .addObject("clientId", pending.clientId()))
        .orElseGet(DemoCallbackController::unknownFlow);
  }

  @PostMapping("/callback/exchange")
  public ModelAndView exchange(final ExchangeForm exchangeForm, HttpSession session) {
    // Taking the flow out of the session first means a double click cannot send the code twice,
    // which Hydra would treat as a replay and answer by revoking the tokens it just issued.
    val pending = pendingAuthorizations.take(session, exchangeForm.state()).orElse(null);
    if (pending == null || pending.code() == null) {
      return unknownFlow();
    }

    val clientSecret = exchangeForm.clientSecret() == null ? "" : exchangeForm.clientSecret();
    val result = demoTokenExchangeService.exchange(pending, clientSecret);
    if (!(result instanceof ExchangeResult.TokensIssued)) {
      // No tokens were issued, so let the user go back and retry, e.g. with the right secret.
      pendingAuthorizations.save(session, exchangeForm.state(), pending);
    }

    return switch (result) {
      case ExchangeResult.TokensIssued tokens ->
          new ModelAndView("tokens")
              .addObject("tokenResponse", tokens.prettyTokenResponse())
              .addObject("idTokenClaims", tokens.prettyIdTokenClaims());
      case ExchangeResult.Failed failed ->
          new ModelAndView(
                  "exchange-failed",
                  HttpStatusCode.valueOf(failed.httpStatus()).is4xxClientError()
                      ? HttpStatus.BAD_REQUEST
                      : HttpStatus.BAD_GATEWAY)
              .addObject("httpStatus", failed.httpStatus())
              .addObject("body", failed.body());
      case ExchangeResult.NoResponse() ->
          new ModelAndView("exchange-failed", HttpStatus.BAD_GATEWAY);
    };
  }

  private static ModelAndView unknownFlow() {
    return new ModelAndView("callback", HttpStatus.BAD_REQUEST).addObject("unknownFlow", true);
  }
}
