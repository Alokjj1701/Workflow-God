package io.workflowgod.server.files;

import io.workflowgod.core.engine.EngineException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadPolicyTest {

    final UploadPolicy policy = new UploadPolicy("", 1);

    private UploadPolicy.Accepted check(String name, byte[] content) throws Exception {
        return policy.check(name, content.length, new ByteArrayInputStream(content));
    }

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void realFilesOfAllowedTypesAreKeptWithTheServersOwnType() throws Exception {
        assertThat(check("Quote.PDF", text("%PDF-1.7 ...")).contentType()).isEqualTo("application/pdf");
        assertThat(check("logo.png", new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0}).contentType()).isEqualTo("image/png");
        assertThat(check("plan.docx", new byte[]{'P', 'K', 3, 4, 20, 0}).contentType()).contains("wordprocessingml");
        assertThat(check("notes.csv", text("a,b\n1,2\n")).contentType()).isEqualTo("text/csv");
    }

    @Test
    void renamedProgramsPagesAndUnknownTypesAreRefused() {
        assertThatThrownBy(() -> check("invoice.pdf", new byte[]{'M', 'Z', (byte) 0x90, 0})).isInstanceOf(EngineException.class)
                .hasMessageContaining("isn't really a .pdf");
        assertThatThrownBy(() -> check("notes.txt", text("<html><script>alert(1)</script>"))).hasMessageContaining("isn't really a .txt");
        assertThatThrownBy(() -> check("setup.exe", new byte[]{'M', 'Z'})).hasMessageContaining("can't be uploaded");
        assertThatThrownBy(() -> check("drawing.svg", text("<svg/>"))).hasMessageContaining("can't be uploaded");
        assertThatThrownBy(() -> check("README", text("hello"))).hasMessageContaining("can't be uploaded");
        assertThatThrownBy(() -> check("empty.txt", new byte[0])).hasMessageContaining("empty");
        assertThatThrownBy(() -> policy.check("big.txt", 2L * 1024 * 1024, new ByteArrayInputStream(text("x")))).hasMessageContaining("bigger than 1 MB");
    }

    @Test
    void programsStayRefusedEvenIfTheSettingListsThem() throws Exception {
        UploadPolicy p = new UploadPolicy("pdf, .exe, html", 25);
        assertThat(p.check("a.pdf", 5, new ByteArrayInputStream(text("%PDF-")))).isNotNull();
        assertThatThrownBy(() -> p.check("a.exe", 2, new ByteArrayInputStream(new byte[]{'M', 'Z'}))).hasMessageContaining("can't be uploaded");
        assertThatThrownBy(() -> p.check("a.png", 8, new ByteArrayInputStream(new byte[8]))).hasMessageContaining("can't be uploaded");
    }

    @Test
    void namesAreCleaned() {
        assertThat(UploadPolicy.cleanName("..\\..\\windows\\evil.pdf")).isEqualTo("evil.pdf");
        assertThat(UploadPolicy.cleanName("/etc/passwd")).isEqualTo("passwd");
        assertThat(UploadPolicy.cleanName("re\u0000port\n.pdf")).isEqualTo("report.pdf");
        assertThat(UploadPolicy.cleanName(".hidden.txt")).isEqualTo("hidden.txt");
        assertThat(UploadPolicy.cleanName("x".repeat(300) + ".pdf")).hasSize(120).endsWith(".pdf");
        assertThat(UploadPolicy.cleanName(null)).isEqualTo("file");
    }
}
