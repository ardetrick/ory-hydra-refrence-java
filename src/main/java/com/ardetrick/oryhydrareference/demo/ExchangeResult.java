package com.ardetrick.oryhydrareference.demo;

public sealed interface ExchangeResult
    permits ExchangeResult.TokensIssued, ExchangeResult.Failed, ExchangeResult.NoResponse {

  record TokensIssued(String prettyTokenResponse, String prettyIdTokenClaims)
      implements ExchangeResult {}

  /** The token endpoint answered without tokens. The body may not be JSON. */
  record Failed(int httpStatus, String body) implements ExchangeResult {}

  /** The token endpoint could not be reached or did not answer in time. */
  record NoResponse() implements ExchangeResult {}
}
