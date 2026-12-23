package io.workflowgod.server;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LikeTest {

    @Test
    void whatIsTypedIsFoundLiterally() {
        assertThat(Like.anywhere("  laptop ")).isEqualTo("%laptop%");
        assertThat(Like.anywhere("50%_off")).isEqualTo("%50\\%\\_off%");
        assertThat(Like.anywhere("C:\\temp")).isEqualTo("%C:\\\\temp%");
        assertThat(Like.anywhere(null)).isEqualTo("%%");
    }
}
