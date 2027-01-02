package com.ardetrick.oryhydrareference.hydra;

/**
 * Hydra does not know the login, consent, or logout challenge, or the challenge has expired. This
 * is a normal outcome of old links and the back button, not a fault: the user has to start again.
 */
public class StaleHydraRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  StaleHydraRequestException(String message, Throwable cause) {
    super(message, cause);
  }
}
