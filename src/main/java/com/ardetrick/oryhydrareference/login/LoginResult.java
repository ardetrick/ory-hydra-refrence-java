package com.ardetrick.oryhydrareference.login;

public sealed interface LoginResult
    permits LoginResult.LoginNotSkippableDisplayLoginUI,
        LoginResult.LoginAcceptedFollowRedirect,
        LoginResult.LoginDeniedInvalidCredentials {

  record LoginAcceptedFollowRedirect(String redirectUrl) implements LoginResult {}

  record LoginDeniedInvalidCredentials() implements LoginResult {}

  record LoginNotSkippableDisplayLoginUI(String loginChallenge) implements LoginResult {}
}
