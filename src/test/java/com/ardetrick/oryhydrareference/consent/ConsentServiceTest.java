package com.ardetrick.oryhydrareference.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ardetrick.oryhydrareference.hydra.AcceptConsentRequest;
import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import java.util.List;
import lombok.val;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import sh.ory.hydra.model.OAuth2ConsentRequest;
import sh.ory.hydra.model.OAuth2RedirectTo;

class ConsentServiceTest {

  // The counterpart to the functional test for unchecking every scope: here there was nothing to
  // check, so the same empty form post must still be accepted.
  @Test
  void allowingAccessIsAcceptedWhenTheClientRequestedNoScopes() {
    val hydraAdminClient = mock(HydraAdminClient.class);
    when(hydraAdminClient.getConsentRequest("challenge"))
        .thenReturn(new OAuth2ConsentRequest().requestedScope(List.of()));
    when(hydraAdminClient.acceptConsentRequest(any()))
        .thenReturn(new OAuth2RedirectTo().redirectTo("accepted"));

    val response =
        new ConsentService(hydraAdminClient)
            .processConsentForm(new ConsentForm("challenge", null, null, null));

    assertThat(response).isEqualTo(new ConsentResponse.Accepted("accepted"));
  }

  @Test
  void scopesTheClientDidNotRequestAreNotGranted() {
    val hydraAdminClient = mock(HydraAdminClient.class);
    when(hydraAdminClient.getConsentRequest("challenge"))
        .thenReturn(new OAuth2ConsentRequest().requestedScope(List.of("openid", "profile")));
    when(hydraAdminClient.acceptConsentRequest(any()))
        .thenReturn(new OAuth2RedirectTo().redirectTo("accepted"));

    new ConsentService(hydraAdminClient)
        .processConsentForm(new ConsentForm("challenge", null, List.of("openid", "admin"), null));

    val accepted = ArgumentCaptor.forClass(AcceptConsentRequest.class);
    verify(hydraAdminClient).acceptConsentRequest(accepted.capture());
    assertThat(accepted.getValue().scopes()).containsExactly("openid");
  }
}
