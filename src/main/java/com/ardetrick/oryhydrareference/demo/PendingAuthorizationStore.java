package com.ardetrick.oryhydrareference.demo;

import jakarta.servlet.http.HttpSession;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.val;
import org.springframework.stereotype.Component;

/**
 * Keeps in-progress flows in the HTTP session, keyed by {@code state}. The session is what ties a
 * callback to the browser that started the flow, and one entry per state lets several tabs run
 * flows at once. Entries expire with the session.
 *
 * <p>Methods are synchronized so that concurrent requests in one session cannot lose an entry or
 * take the same one twice.
 */
@Component
class PendingAuthorizationStore {

  static final int MAX_PER_SESSION = 20;

  private static final String SESSION_ATTRIBUTE = PendingAuthorizationStore.class.getName();

  synchronized void save(HttpSession session, String state, PendingAuthorization pending) {
    val all = read(session);
    all.put(state, pending);
    // Abandoned flows never come back to be removed, so drop the oldest ones.
    while (all.size() > MAX_PER_SESSION) {
      all.remove(all.keySet().iterator().next());
    }
    session.setAttribute(SESSION_ATTRIBUTE, all);
  }

  /**
   * Records the code Hydra returned for this state. A state accepts only one code: reloading the
   * callback page works, but a different code for the same state is refused.
   */
  synchronized Optional<PendingAuthorization> acceptCode(
      HttpSession session, String state, String code) {
    val pending = read(session).get(state);
    if (pending == null || (pending.code() != null && !pending.code().equals(code))) {
      return Optional.empty();
    }
    val withCode = pending.withCode(code);
    save(session, state, withCode);
    return Optional.of(withCode);
  }

  /** Removes and returns the flow, so each one can be used only once. */
  synchronized Optional<PendingAuthorization> take(HttpSession session, String state) {
    val all = read(session);
    val pending = all.remove(state);
    session.setAttribute(SESSION_ATTRIBUTE, all);
    return Optional.ofNullable(pending);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, PendingAuthorization> read(HttpSession session) {
    val stored = (Map<String, PendingAuthorization>) session.getAttribute(SESSION_ATTRIBUTE);
    return stored == null ? new LinkedHashMap<>() : new LinkedHashMap<>(stored);
  }
}
