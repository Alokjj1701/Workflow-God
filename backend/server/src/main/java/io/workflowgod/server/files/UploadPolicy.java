package io.workflowgod.server.files;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.WgProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides which uploaded files are kept. A file must have an allowed extension, be no bigger than the
 * limit, not be empty, and its first bytes must match what its extension says it is: a program renamed
 * to "invoice.pdf", or a web page renamed to "notes.txt", is refused. The name is cleaned and the type
 * the browser claimed is ignored; the server decides the type from the extension.
 *
 * <p>Allowed types come from {@code workflow-god.upload-types} (extensions, comma separated); the
 * default covers office documents, PDFs, pictures, text, CSV, email and zip files. Web pages, SVG
 * pictures and programs are never allowed, whatever the setting says, because a browser can run them.
 */
@Component
public class UploadPolicy {

    /** Extension to the type the server sends back when the file is downloaded. */
    static final Map<String, String> TYPES = new LinkedHashMap<>();

    static {
        TYPES.put("pdf", "application/pdf");
        TYPES.put("png", "image/png");
        TYPES.put("jpg", "image/jpeg");
        TYPES.put("jpeg", "image/jpeg");
        TYPES.put("gif", "image/gif");
        TYPES.put("webp", "image/webp");
        TYPES.put("txt", "text/plain");
        TYPES.put("csv", "text/csv");
        TYPES.put("eml", "message/rfc822");
        TYPES.put("msg", "application/vnd.ms-outlook");
        TYPES.put("doc", "application/msword");
        TYPES.put("xls", "application/vnd.ms-excel");
        TYPES.put("ppt", "application/vnd.ms-powerpoint");
        TYPES.put("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        TYPES.put("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        TYPES.put("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");
        TYPES.put("odt", "application/vnd.oasis.opendocument.text");
        TYPES.put("ods", "application/vnd.oasis.opendocument.spreadsheet");
        TYPES.put("zip", "application/zip");
    }

    private static final Set<String> NEVER = Set.of("html", "htm", "xhtml", "svg", "js", "mjs", "exe", "dll", "bat", "cmd", "com", "msi",
            "sh", "ps1", "vbs", "jar", "scr", "hta", "php", "jsp", "asp", "aspx", "py", "rb", "pl", "app", "dmg", "iso", "lnk");

    public record Accepted(String name, String contentType) {
    }

    private final Set<String> allowed;
    private final long maxBytes;

    @Autowired
    public UploadPolicy(WgProperties props) {
        this(props.uploadTypes(), props.uploadMaxMbOrDefault());
    }

    UploadPolicy(String types, int maxMb) {
        Set<String> wanted = types == null || types.isBlank() ? TYPES.keySet()
                : Arrays.stream(types.split(",")).map(t -> t.strip().toLowerCase(Locale.ROOT).replaceFirst("^\\.", "")).collect(Collectors.toSet());
        this.allowed = wanted.stream().filter(TYPES::containsKey).filter(t -> !NEVER.contains(t)).collect(Collectors.toUnmodifiableSet());
        this.maxBytes = maxMb * 1024L * 1024L;
    }

    /** Checks a file before it is stored. Throws a plain message when it is refused. */
    public Accepted check(String originalName, long size, InputStream content) throws IOException {
        String name = cleanName(originalName);
        String ext = extension(name);
        if (ext.isEmpty() || !allowed.contains(ext)) {
            throw refuse("Files of this type can't be uploaded here. Allowed: " + String.join(", ", allowed.stream().sorted().toList()));
        }
        if (size <= 0) {
            throw refuse("That file is empty");
        }
        if (size > maxBytes) {
            throw refuse("That file is bigger than " + (maxBytes / 1024 / 1024) + " MB");
        }
        byte[] head = content.readNBytes(8192);
        if (!looksLike(ext, head)) {
            throw refuse("That file isn't really a ." + ext + " file, so it wasn't uploaded");
        }
        return new Accepted(name, TYPES.get(ext));
    }

    /** Keeps the last part of the name, without control characters or path tricks, at most 120 characters. */
    static String cleanName(String original) {
        String n = original == null ? "" : original;
        n = n.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1);
        n = n.replaceAll("[\\p{Cntrl}\"<>|:*?]", "").strip();
        while (n.startsWith(".")) {
            n = n.substring(1);
        }
        if (n.isBlank()) {
            n = "file";
        }
        if (n.length() > 120) {
            String ext = extension(n);
            n = n.substring(0, 120 - ext.length() - 1) + "." + ext;
        }
        return n;
    }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static boolean looksLike(String ext, byte[] b) {
        return switch (ext) {
            case "pdf" -> starts(b, "%PDF-".getBytes(StandardCharsets.US_ASCII));
            case "png" -> starts(b, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            case "jpg", "jpeg" -> starts(b, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            case "gif" -> starts(b, "GIF87a".getBytes(StandardCharsets.US_ASCII)) || starts(b, "GIF89a".getBytes(StandardCharsets.US_ASCII));
            case "webp" -> b.length >= 12 && starts(b, "RIFF".getBytes(StandardCharsets.US_ASCII))
                    && new String(b, 8, 4, StandardCharsets.US_ASCII).equals("WEBP");
            case "docx", "xlsx", "pptx", "odt", "ods", "zip" -> starts(b, new byte[]{'P', 'K', 3, 4}) || (ext.equals("zip") && starts(b, new byte[]{'P', 'K', 5, 6}));
            case "doc", "xls", "ppt", "msg" -> starts(b, new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1});
            case "txt", "csv", "eml" -> plainText(b);
            default -> false;
        };
    }

    private static boolean starts(byte[] b, byte[] prefix) {
        if (b.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (b[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    /** Text with no zero bytes that doesn't start like a web page or script. */
    private static boolean plainText(byte[] b) {
        for (byte x : b) {
            if (x == 0) {
                return false;
            }
        }
        String start = new String(b, StandardCharsets.UTF_8).stripLeading().toLowerCase(Locale.ROOT);
        return !(start.startsWith("<!doctype") || start.startsWith("<html") || start.startsWith("<script") || start.startsWith("<svg")
                || start.startsWith("<?xml") || start.contains("<script"));
    }

    private static EngineException refuse(String message) {
        return new EngineException(EngineException.Kind.INVALID, message, Map.of("file", message));
    }
}
