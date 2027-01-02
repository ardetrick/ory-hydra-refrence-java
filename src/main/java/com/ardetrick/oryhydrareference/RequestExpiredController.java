package com.ardetrick.oryhydrareference;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Renders the expired page for a POST that Spring Security rejected. That happens before any
 * controller runs, so an exception handler never sees it. Spring Security forwards here instead,
 * keeping the original method and the 403 status.
 */
@Controller
public class RequestExpiredController {

  static final String PATH = "/request-expired";

  @RequestMapping(PATH)
  public String requestExpired() {
    return "request-expired";
  }
}
