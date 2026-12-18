package io.workflowgod.core;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.UserFile;
import io.workflowgod.core.model.AppDefinition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Stream;

public final class SampleApp {

    public static final Path DIR = Path.of("../../apps/proposal-review").toAbsolutePath().normalize();

    private SampleApp() {
    }

    public static AppDefinition load() {
        LoadResult r = Checker.check(DIR);
        if (!r.ok()) {
            throw new IllegalStateException("Sample app is broken: " + r.problems());
        }
        return r.app();
    }

    public static Map<String, User> users() {
        return UserFile.load(DIR.resolve("sample-users.yaml"));
    }

    /** A throwaway copy of the sample app that a test can break. */
    public static Path copy(Path target) throws IOException {
        try (Stream<Path> s = Files.walk(DIR)) {
            for (Path p : s.sorted(Comparator.naturalOrder()).toList()) {
                Path dest = target.resolve(DIR.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(p, dest);
                }
            }
        }
        return target;
    }
}
