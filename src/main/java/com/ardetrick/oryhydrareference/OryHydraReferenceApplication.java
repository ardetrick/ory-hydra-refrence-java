package com.ardetrick.oryhydrareference;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;

@SpringBootApplication
public class OryHydraReferenceApplication {

  public static void main(String[] args) {
    SpringApplication.run(OryHydraReferenceApplication.class, args);
  }

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http) {
    // CSRF protection is on by default, so every form that POSTs to this app must include the
    // _csrf hidden input (see the templates).
    http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
        // Every request is permitted, so the only thing denied is a POST with a missing or expired
        // CSRF token. For a real user that means the form was left open until the session ended.
        .exceptionHandling(exceptions -> exceptions.accessDeniedPage(RequestExpiredController.PATH))
        // Spring Security's built-in LogoutFilter intercepts POST /logout before it can reach any
        // controller and redirects to its own /login?logout. This app's /logout is Hydra's logout
        // challenge endpoint, not an app-session logout, so the filter must be disabled for
        // LogoutController to receive the submitted form.
        .logout(AbstractHttpConfigurer::disable);
    return http.build();
  }
}
