package io.workflowgod.server.design;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.design.DesignService.DesignFile;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The designer may only write design files inside the app folder. */
class DesignServiceTest {

    private static List<DesignFile> files(String... paths) {
        return Arrays.stream(paths).map(p -> new DesignFile(p, "x: 1\n")).toList();
    }

    @Test
    void acceptsDesignFiles() {
        assertDoesNotThrow(() -> DesignService.validate(files(
                "app.yaml", "groups.yaml", "sample-users.yaml", "fields/a.yaml", "question-sets/b-c.yaml", "tasks/d_e.yaml", "workflows/f.yaml", "tests/g.yaml")));
    }

    @Test
    void refusesPathsOutsideTheDesign() {
        for (String bad : List.of("../app.yaml", "tasks/../../evil.yaml", "/etc/passwd", "tasks/a/b.yaml", "users.yaml", "people/sample-users.yaml",
                "other/a.yaml", "tasks/A.yaml", "tasks/a.yml", "tasks/.hidden.yaml", "", "tasks/")) {
            assertThrows(EngineException.class, () -> DesignService.validate(files(bad)), bad);
        }
    }

    @Test
    void refusesDuplicatesAndEmptyDrafts() {
        assertThrows(EngineException.class, () -> DesignService.validate(files("app.yaml", "app.yaml")));
        assertThrows(EngineException.class, () -> DesignService.validate(List.of()));
        assertThrows(EngineException.class, () -> DesignService.validate(null));
    }
}
