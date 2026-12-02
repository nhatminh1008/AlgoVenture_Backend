package edu.algoventure;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

final class ClassroomJoinCodeTestSupport {
  private ClassroomJoinCodeTestSupport() {}

  static String issueJoinCode(MockMvc mvc, ObjectMapper json, MockHttpSession instructor, String classId)
      throws Exception {
    var response = mvc.perform(post("/api/instructor/classes/{classId}/join-code", classId)
        .session(instructor).with(csrf())).andExpect(status().isOk()).andReturn().getResponse();
    return json.readTree(response.getContentAsByteArray()).path("code").asText();
  }
}
