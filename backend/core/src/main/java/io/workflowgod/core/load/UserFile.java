package io.workflowgod.core.load;

import com.fasterxml.jackson.databind.JsonNode;
import io.workflowgod.core.engine.User;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Reads sample-users.yaml: the people used to try an app locally and in saved test cases. */
public final class UserFile {

    private UserFile() {
    }

    public static Map<String, User> load(Path file) {
        Map<String, User> users = new LinkedHashMap<>();
        if (!Files.exists(file)) {
            return users;
        }
        try {
            JsonNode root = Yaml.YAML.readTree(file.toFile());
            if (root == null) {
                return users;
            }
            root.fields().forEachRemaining(e -> {
                Set<String> groups = new LinkedHashSet<>();
                e.getValue().path("groups").forEach(g -> groups.add(g.asText()));
                users.put(e.getKey(), new User(e.getKey(), e.getValue().path("name").asText(e.getKey()), groups));
            });
            return users;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
