package com.ardetrick.oryhydrareference.hydra;

/** Hydra could not be reached or failed with a 5xx. An outage, never the user's fault. */
public class HydraUnavailableException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  HydraUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
