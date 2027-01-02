package com.ardetrick.oryhydrareference.demo;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ardetrick.oryhydrareference.hydra.HydraAdminClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(DemoController.class)
@Import({
  HydraAdminClient.class,
  HydraAdminClient.Properties.class,
  PendingAuthorizationStore.class
})
// Nothing listens on port 1, so every call to Hydra fails to connect.
@TestPropertySource(properties = "reference-app.hydra.base-path=http://localhost:1")
class DemoControllerTest {

  @Autowired MockMvc mockMvc;

  @ParameterizedTest
  @ValueSource(strings = {"/", "/demo/start?client_id=x"})
  void unreachableHydraShowsTheOutagePage(String path) throws Exception {
    mockMvc
        .perform(get(path))
        .andExpect(status().isBadGateway())
        .andExpect(content().string(containsString("Something went wrong on our side")));
  }
}
