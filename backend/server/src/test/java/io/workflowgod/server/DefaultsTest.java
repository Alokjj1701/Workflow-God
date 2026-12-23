package io.workflowgod.server;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Settings that keep a real server safe unless someone asks otherwise. */
class DefaultsTest {

    @Test
    void samplePeopleAreOnlyLoadedWhenAskedFor() throws Exception {
        assertFalse(new WgProperties(null, null, "data", null, null, null, null, null, null, null, null, null, null).seed(), "unset means off");
        assertFalse(new WgProperties(null, null, "data", false, null, null, null, null, null, null, null, null, null).seed());
        assertTrue(new WgProperties(null, null, "data", true, null, null, null, null, null, null, null, null, null).seed());
        String main = Files.readString(Path.of("src/main/resources/application.yml"));
        assertTrue(main.contains("seed-sample-users: ${WG_SEED_SAMPLE_USERS:false}"), "off in the normal settings");
        String dev = Files.readString(Path.of("src/main/resources/application-dev.yml"));
        assertTrue(dev.contains("seed-sample-users: ${WG_SEED_SAMPLE_USERS:true}"), "on in the dev profile");
    }
}
