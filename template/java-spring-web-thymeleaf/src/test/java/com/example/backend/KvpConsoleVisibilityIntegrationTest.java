package com.example.backend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class KvpConsoleVisibilityIntegrationTest {

    @Test
    void wovenEntryLogRendersTheKvpFieldOnTheConsole(CapturedOutput output) {
        String greeting = new GreetingService().greet("prunus");

        assertThat(greeting).isEqualTo("Hello, prunus!");
        assertThat(output.getOut()).containsPattern("\\[ENTER].*requestId=\"demo-request-id\"");
    }
}
