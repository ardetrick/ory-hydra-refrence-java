package com.ardetrick.oryhydrareference.login;

import com.ardetrick.oryhydrareference.hydra.AcceptLoginRequest;
import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import com.ardetrick.oryhydrareference.login.LoginResult.LoginAcceptedFollowRedirect;
import com.ardetrick.oryhydrareference.login.LoginResult.LoginDeniedInvalidCredentials;
import com.ardetrick.oryhydrareference.login.LoginResult.LoginNotSkippableDisplayLoginUI;
import com.ardetrick.oryhydrareference.login.LoginResult.LoginRequestNotFound;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class LoginService {

  @NonNull HydraAdminClient hydraAdminClient;

  public LoginResult processInitialLoginRequest(@NonNull String loginChallenge) {
    val maybeLoginRequest = hydraAdminClient.getLoginRequest(loginChallenge);
    if (maybeLoginRequest.isEmpty()) {
      return new LoginRequestNotFound();
    }

    val loginRequest = maybeLoginRequest.get();

    if (loginRequest.getSkip()) {
      // skip=true means Hydra recognized an existing remembered login session (only a prior
      // accept with remember=true creates one), so accept without showing the login UI.
      // remember=false does not end that session — it declines to extend it, matching Ory's
      // reference implementation; sliding-session behavior is available via
      // extend_session_lifespan=true instead. Follow the accept response's redirect:
      // redirecting back to the original request URL would replay the authorization request
      // and loop straight back here.
      val completedRequest =
          hydraAdminClient.acceptLoginRequest(
              AcceptLoginRequest.builder()
                  .loginChallenge(loginChallenge)
                  .subject(loginRequest.getSubject())
                  .remember(false)
                  .build());
      return new LoginAcceptedFollowRedirect(completedRequest.getRedirectTo());
    }

    return new LoginNotSkippableDisplayLoginUI(loginChallenge);
  }

  public LoginResult processSubmittedLoginRequest(
      @NonNull String loginChallenge, LoginForm loginForm) {
    val maybeLoginRequest = hydraAdminClient.getLoginRequest(loginChallenge);
    if (maybeLoginRequest.isEmpty()) {
      return new LoginRequestNotFound();
    }

    val maybeSubject = authenticate(loginForm.loginEmail(), loginForm.loginPassword());
    if (maybeSubject.isEmpty()) {
      return new LoginDeniedInvalidCredentials();
    }

    val completedRequest =
        hydraAdminClient.acceptLoginRequest(
            AcceptLoginRequest.builder()
                .loginChallenge(loginChallenge)
                .subject(maybeSubject.get())
                .remember(loginForm.isRemember())
                .build());

    return new LoginAcceptedFollowRedirect(completedRequest.getRedirectTo());
  }

  /**
   * Checks the credentials and returns the subject to report to Hydra, or empty if they are
   * invalid.
   *
   * <p>Naive authentication logic. In reality this should delegate to a real authentication system
   * and return the immutable internal ID of the user it found, not the email that was typed in. The
   * subject becomes the {@code sub} claim in the tokens Hydra issues, so it should never change or
   * be reassigned, and emails do both. This demo returns the email for readability.
   */
  private static Optional<String> authenticate(String email, String password) {
    if ("foo@bar.com".equals(email) && "password".equals(password)) {
      return Optional.of("foo@bar.com");
    }

    return Optional.empty();
  }
}
