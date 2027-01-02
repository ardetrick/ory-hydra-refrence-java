package com.ardetrick.oryhydrareference.demo;

/**
 * The Java object representing the data submitted by the exchange form in callback.ftlh. The code,
 * redirect URI, client ID and PKCE verifier are deliberately absent: they come from the session.
 */
public record ExchangeForm(String state, String clientSecret) {}
