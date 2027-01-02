package com.ardetrick.oryhydrareference.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PkceTest {

  @Test
  void challenge_matchesRfc7636AppendixB() {
    assertThat(Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        .isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
  }

  @Test
  void randomToken_isAValidVerifier() {
    assertThat(Pkce.randomToken()).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(Pkce.randomToken());
  }
}
