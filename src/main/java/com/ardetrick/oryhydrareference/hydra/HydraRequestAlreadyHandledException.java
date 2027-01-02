package com.ardetrick.oryhydrareference.hydra;

import lombok.Getter;

/** Hydra already completed this request (410) and says where to send the user instead. */
@Getter
public class HydraRequestAlreadyHandledException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final String redirectTo;

  HydraRequestAlreadyHandledException(String redirectTo, Throwable cause) {
    super("Hydra request was already handled", cause);
    this.redirectTo = redirectTo;
  }
}
