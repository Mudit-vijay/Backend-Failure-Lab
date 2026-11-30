package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class LabDefinitionTest {
    @TempDir Path temporary;

    @Test void detectsModifiedTrustedBaseBeforeExecution() throws Exception {
        var original = LabDefinition.load(ProjectWorkspaceTest.labPath());
        Files.copy(ProjectWorkspaceTest.labPath().resolve("lab.yaml"), temporary.resolve("lab.yaml"));
        for (var entry : original.baseFiles().entrySet()) {
            Path target = temporary.resolve("base").resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, entry.getValue());
        }
        Files.writeString(temporary.resolve("base/pom.xml"), "modified build");
        assertThrows(IllegalArgumentException.class, () -> LabDefinition.load(temporary));
    }

    @Test void fingerprintIsIndependentOfMapOrderButBindsBothNamesAndContents() {
        var first = new LinkedHashMap<String, String>();
        first.put("b.java", "second"); first.put("a.java", "first");
        assertEquals(LabDefinition.fingerprint(first), LabDefinition.fingerprint(Map.of("a.java", "first", "b.java", "second")));
        assertNotEquals(LabDefinition.fingerprint(first), LabDefinition.fingerprint(Map.of("renamed.java", "first", "b.java", "second")));
    }

    @Test void malformedUtf8CannotBeSilentlyReplaced() throws Exception {
        Path source = temporary.resolve("file.java");
        Files.write(source, new byte[]{(byte) 0xc3, 0x28});
        assertThrows(IllegalArgumentException.class, () -> LabDefinition.readText(source, 1024));
    }
}
