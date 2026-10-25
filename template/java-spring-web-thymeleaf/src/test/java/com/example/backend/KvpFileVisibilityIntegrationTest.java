package com.example.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        properties = {
            "logging.config=classpath:logback-file-probe.xml",
            "logging.file.name=" + KvpFileVisibilityIntegrationTest.PROBE_LOG_PATH
        })
class KvpFileVisibilityIntegrationTest {

    static final String PROBE_LOG_PATH = "build/kvp-file-probe.log";
    private static final Path PROBE_LOG = Path.of(PROBE_LOG_PATH);

    // Boot 4.1.2+ keeps a paused cached context's logging initialized: release it on entry so logging.config
    // applies here, and on exit so the next context is not left writing to the probe file only.
    @BeforeAll
    @AfterAll
    static void releaseSharedLoggingSystem() {
        LoggingSystem.get(KvpFileVisibilityIntegrationTest.class.getClassLoader())
                .cleanUp();
    }

    @AfterEach
    void removeProbeLog() throws Exception {
        Files.deleteIfExists(PROBE_LOG);
    }

    @Test
    void wovenEntryLogRendersTheKvpFieldInTheFile() throws Exception {
        String greeting = new GreetingService().greet("prunus");

        assertThat(greeting).isEqualTo("Hello, prunus!");
        assertThat(Files.readString(PROBE_LOG)).containsPattern("\\[ENTER].*requestId=\"demo-request-id\"");
    }
}
