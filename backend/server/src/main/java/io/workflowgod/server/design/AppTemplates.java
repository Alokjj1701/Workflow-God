package io.workflowgod.server.design;

import io.workflowgod.core.engine.EngineException;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The files a new workflow starts with. */
final class AppTemplates {

    private AppTemplates() {
    }

    /** A ready-made workflow for a common job, kept under {@code starters/<id>/} on the classpath. */
    record Starter(String id, String name, String description) {
    }

    static final List<Starter> STARTERS = List.of(
            new Starter("purchase-request", "Purchase request",
                    "Ask to buy something. The manager approves, Finance checks amounts over 5,000, and Purchasing places the order."),
            new Starter("time-off", "Time off request",
                    "Ask for time off. The manager approves the dates and HR records them."),
            new Starter("access-request", "Access request",
                    "Ask for access to a system. The manager approves and IT sets it up."));

    /** The files of a starter, as they are written in its folder. */
    static List<DesignService.DesignFile> starter(String id) {
        if (STARTERS.stream().noneMatch(st -> st.id().equals(id))) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no starter '" + id + "'");
        }
        String prefix = "starters/" + id + "/";
        try {
            var resolver = new PathMatchingResourcePatternResolver(AppTemplates.class.getClassLoader());
            List<DesignService.DesignFile> out = new ArrayList<>();
            for (var r : resolver.getResources("classpath*:" + prefix + "**/*.yaml")) {
                String url = r.getURL().toString();
                String path = url.substring(url.lastIndexOf(prefix) + prefix.length());
                try (var in = r.getInputStream()) {
                    out.add(new DesignService.DesignFile(path, new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
            out.sort(Comparator.comparing(DesignService.DesignFile::path));
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A small, working two-step workflow to build on: a request, then an approval. */
    static List<DesignService.DesignFile> blank(String key, String name, String description) {
        List<DesignService.DesignFile> f = new ArrayList<>();
        f.add(new DesignService.DesignFile("app.yaml", """
                key: %s
                name: %s
                description: %s
                start: main
                case_title: "{request_title}"
                # Who can start a case: list teams here, or leave it out so everyone can.
                admins: [Admins]
                """.formatted(key, quote(name), quote(description.isEmpty() ? "Someone makes a request and a team approves or rejects it." : description))));
        f.add(new DesignService.DesignFile("groups.yaml", """
                Approvers:
                  description: Approve or reject requests
                Admins:
                  description: Can reopen cases and fix answers
                """));
        f.add(new DesignService.DesignFile("fields/request.yaml", """
                request_title:
                  label: What do you need?
                  type: text
                  help: A short title, shown in lists
                  rules: { required: true, max_length: 120 }
                request_details:
                  label: Tell us more
                  type: long_text
                  rules: { required: true, max_length: 4000 }
                needed_by:
                  label: When do you need it by?
                  type: date
                """));
        f.add(new DesignService.DesignFile("fields/decision.yaml", """
                decision_notes:
                  label: Notes for the requester
                  type: long_text
                """));
        f.add(new DesignService.DesignFile("tasks/request.yaml", """
                key: request
                number: 1
                title: Make the request
                description: Say what you need and why.
                assigned_to: starter
                form:
                  - section: Your request
                    fields:
                      - request_title
                      - request_details
                      - needed_by
                buttons:
                  submit: { label: Send for approval }
                attachments: { allowed: true, max_files: 5 }
                """));
        f.add(new DesignService.DesignFile("tasks/approval.yaml", """
                key: approval
                number: 2
                title: Approve the request
                description: Read the request, then approve or reject it.
                assigned_to: group:Approvers
                due_in: 2d
                form:
                  - section: The request
                    read_only: true
                    fields:
                      - request_title
                      - request_details
                      - needed_by
                  - section: Your decision
                    fields:
                      - decision_notes
                buttons:
                  submit: { label: Approve }
                  return: { label: Ask for changes, to: [request], comment: required }
                  reject: { label: Reject, reason: required }
                """));
        f.add(new DesignService.DesignFile("workflows/main.yaml", """
                key: main
                title: %s
                steps:
                  - task: request
                  - task: approval
                    after: request
                """.formatted(quote(name))));
        return f;
    }

    /** A copy of another app's files under a new key, name and description. */
    static List<DesignService.DesignFile> renamed(List<DesignService.DesignFile> files, String key, String name, String description) {
        List<DesignService.DesignFile> out = new ArrayList<>();
        for (DesignService.DesignFile f : files) {
            out.add(f.path().equals("app.yaml") ? new DesignService.DesignFile("app.yaml", renameApp(f.content(), key, name, description)) : f);
        }
        return out;
    }

    /** Replaces the key, name and description lines of app.yaml, keeping everything else as written. */
    static String renameApp(String yaml, String key, String name, String description) {
        List<String> out = new ArrayList<>();
        boolean skippingDescription = false;
        boolean hadDescription = false;
        for (String line : yaml.split("\n", -1)) {
            if (skippingDescription && (line.startsWith(" ") || line.startsWith("\t"))) {
                continue;
            }
            skippingDescription = false;
            if (line.startsWith("key:")) {
                out.add("key: " + key);
            } else if (line.startsWith("name:")) {
                out.add("name: " + quote(name));
            } else if (line.startsWith("description:")) {
                hadDescription = true;
                skippingDescription = true;
                if (!description.isEmpty()) {
                    out.add("description: " + quote(description));
                } else {
                    out.add(line);
                    skippingDescription = false;
                }
            } else {
                out.add(line);
            }
        }
        if (!hadDescription && !description.isEmpty()) {
            out.add(2, "description: " + quote(description));
        }
        return String.join("\n", out);
    }

    /** A YAML double-quoted string (JSON rules), safe for any text. */
    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }
}
