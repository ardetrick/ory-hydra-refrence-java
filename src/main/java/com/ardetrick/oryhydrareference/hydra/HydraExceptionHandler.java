package com.ardetrick.oryhydrareference.hydra;

import com.ardetrick.oryhydrareference.modelandview.ModelAndViewUtils;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

/**
 * Turns failed Hydra calls into pages, the same way for login, consent, and logout. Stale requests
 * and outages get different pages and status codes so that an outage is never mistaken for an
 * expired link. Anything else Hydra rejects is a bug in this app and stays a plain 500.
 */
@Slf4j
@ControllerAdvice
public class HydraExceptionHandler {

  @ExceptionHandler
  ModelAndView handle(HydraRequestAlreadyHandledException e) {
    return ModelAndViewUtils.redirectToDifferentContext(e.getRedirectTo());
  }

  @ExceptionHandler
  ModelAndView handle(StaleHydraRequestException e) {
    log.info("Showing the expired page: {}", e.getMessage());
    return new ModelAndView("request-expired", Map.of(), HttpStatus.GONE);
  }

  @ExceptionHandler
  ModelAndView handle(HydraUnavailableException e) {
    log.error("Hydra is unavailable", e);
    return new ModelAndView("hydra-unavailable", Map.of(), HttpStatus.BAD_GATEWAY);
  }
}
