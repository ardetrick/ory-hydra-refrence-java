package com.ardetrick.oryhydrareference.consent;

import com.ardetrick.oryhydrareference.consent.ConsentResponse.Accepted;
import com.ardetrick.oryhydrareference.consent.ConsentResponse.Denied;
import com.ardetrick.oryhydrareference.consent.ConsentResponse.DisplayUI;
import com.ardetrick.oryhydrareference.consent.ConsentResponse.Skip;
import com.ardetrick.oryhydrareference.hydra.AcceptConsentRequest;
import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import com.ardetrick.oryhydrareference.hydra.RejectConsentRequest;
import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.val;
import org.springframework.stereotype.Service;
import sh.ory.hydra.model.OAuth2ConsentRequest;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class ConsentService {

  @NonNull HydraAdminClient hydraAdminClient;

  public ConsentResponse processInitialConsentRequest(@NonNull final String consentChallenge) {
    val consentRequest = hydraAdminClient.getConsentRequest(consentChallenge);

    if (Boolean.TRUE.equals(consentRequest.getSkip())) {
      val acceptConsentRequest =
          AcceptConsentRequest.builder()
              .consentChallenge(consentChallenge)
              .remember(true)
              .grantAccessTokenAudience(consentRequest.getRequestedAccessTokenAudience())
              .scopes(consentRequest.getRequestedScope())
              .build();
      val acceptConsentResponse = hydraAdminClient.acceptConsentRequest(acceptConsentRequest);
      return new Skip(acceptConsentResponse.getRedirectTo());
    }

    return new DisplayUI(
        clientName(consentRequest),
        RequestedScope.fromNames(consentRequest.getRequestedScope()),
        consentChallenge);
  }

  // The consent challenge names the client asking for access. Prefer its display name, falling back
  // to the client id, so the consent screen can tell the user who is requesting access.
  private static String clientName(OAuth2ConsentRequest consentRequest) {
    val client = consentRequest.getClient();
    if (client == null) {
      return "An application";
    }
    if (client.getClientName() != null && !client.getClientName().isBlank()) {
      return client.getClientName();
    }
    return client.getClientId();
  }

  public ConsentResponse processConsentForm(@NonNull final ConsentForm consentForm) {
    val consentChallenge = consentForm.consentChallenge();

    if (consentForm.isDenied()) {
      return deny(consentChallenge, "user denied access");
    }

    val consentRequest = hydraAdminClient.getConsentRequest(consentChallenge);

    // Hydra does not check the granted scopes against the requested ones, and the form can be
    // edited
    // in the browser, so drop anything the client did not ask for.
    val requestedScopes = consentRequest.getRequestedScope();
    val submittedScopes = consentForm.scopesOrEmpty();
    val grantedScopes = requestedScopes.stream().filter(submittedScopes::contains).toList();

    // Hydra also accepts a consent that grants nothing, and the client gets an access token with an
    // empty scope instead of an error. Report it as a denial, unless the client requested no scopes
    // and there was nothing to check.
    if (grantedScopes.isEmpty() && !requestedScopes.isEmpty()) {
      return deny(consentChallenge, "user granted none of the requested scopes");
    }

    val acceptConsentRequest =
        AcceptConsentRequest.builder()
            .consentChallenge(consentChallenge)
            .remember(consentForm.isRemember())
            .grantAccessTokenAudience(consentRequest.getRequestedAccessTokenAudience())
            .scopes(grantedScopes)
            .build();

    val oauth2RedirectTo = hydraAdminClient.acceptConsentRequest(acceptConsentRequest);

    return new Accepted(oauth2RedirectTo.getRedirectTo());
  }

  private ConsentResponse deny(String consentChallenge, String errorDescription) {
    val rejectConsentRequest =
        RejectConsentRequest.builder()
            .consentChallenge(consentChallenge)
            .error("access_denied")
            .errorDescription(errorDescription)
            .build();
    val rejectConsentResponse = hydraAdminClient.rejectConsentRequest(rejectConsentRequest);
    return new Denied(rejectConsentResponse.getRedirectTo());
  }
}
