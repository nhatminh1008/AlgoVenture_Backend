package edu.algoventure;

import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Reproduce the Unity transport's persistent installation header on issued games, logs and completions. */
@TestConfiguration(proxyBeanMethods=false)
class ClassroomDeviceFixture {
    @Bean
    MockMvcBuilderCustomizer classroomDevice() {
        return builder -> builder.defaultRequest(MockMvcRequestBuilders.get("/")
                .header("X-Classroom-Device", "fixture-installation"));
    }
}
