package io.workflowgod.server.cases;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MentionsTest {

    @Test
    void findsLoginsWrittenWithAnAtSign() {
        assertThat(Comments.mentionedLogins("@priya can you check this? Thanks @lena.gomes.")).containsExactly("priya", "lena.gomes");
        assertThat(Comments.mentionedLogins("Ask @priya, then @priya again")).containsExactly("priya");
    }

    @Test
    void ignoresEmailAddressesAndLoneSigns() {
        assertThat(Comments.mentionedLogins("Mail asha@example.com or reply @ the top")).isEmpty();
        assertThat(Comments.mentionedLogins("(@vikram)")).containsExactly("vikram");
    }

    @Test
    void stopsAtTwentyNames() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            s.append("@user").append(i).append(' ');
        }
        assertThat(Comments.mentionedLogins(s.toString())).hasSize(20);
    }
}
