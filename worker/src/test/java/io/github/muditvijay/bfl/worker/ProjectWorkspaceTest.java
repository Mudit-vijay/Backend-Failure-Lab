package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ProjectWorkspaceTest {
    @TempDir Path temporary;

    static Path labPath() { return Path.of("../labs/spring-idempotency/v1").toAbsolutePath().normalize(); }

    @Test void twoReplacementsAreCombinedWithAllTheUnchangedBaseFiles() throws Exception {
        var lab = LabDefinition.load(labPath());
        var changes = Map.of("src/main/java/bfl/lab/OrderService.java", "// service replacement",
                "src/main/java/bfl/lab/IdempotencyStore.java", "// store replacement");
        var assembled = ProjectWorkspace.assemble(lab, changes);
        assertEquals(lab.baseFiles().size(), assembled.size());
        assertEquals(lab.baseFiles().get("pom.xml"), assembled.get("pom.xml"));
        assertEquals("// service replacement", assembled.get("src/main/java/bfl/lab/OrderService.java"));
        assertNotEquals(lab.baseSha256(), LabDefinition.fingerprint(assembled));
        assertEquals(lab.baseSha256(), LabDefinition.fingerprint(ProjectWorkspace.assemble(lab, Map.of())));
    }

    @Test void refusesBuildConfigurationAndNewSourceFiles() throws Exception {
        var lab = LabDefinition.load(labPath());
        assertThrows(IllegalArgumentException.class, () -> ProjectWorkspace.assemble(lab, Map.of("pom.xml", "replacement")));
        assertThrows(IllegalArgumentException.class, () -> ProjectWorkspace.assemble(lab,
                Map.of("src/main/java/bfl/lab/Other.java", "class Other {}")));
    }

    @Test void rejectsTraversalAbsoluteAndWindowsStylePaths() throws Exception {
        var lab = LabDefinition.load(labPath());
        for (String path : new String[]{"../../outside.java", "/etc/passwd", "C:\\Main.java",
                "src/../pom.xml", "src//Main.java"}) {
            assertThrows(IllegalArgumentException.class, () -> ProjectWorkspace.assemble(lab, Map.of(path, "source")));
        }
    }

    @Test void enforcesUtf8ByteLimitOnReplacementFiles() throws Exception {
        var lab = LabDefinition.load(labPath());
        assertThrows(IllegalArgumentException.class, () -> ProjectWorkspace.assemble(lab,
                Map.of("src/main/java/bfl/lab/OrderService.java", "界".repeat(22_000))));
    }

    @Test void assembledSnapshotDoesNotChangeWithTheOriginalReplacementFile() throws Exception {
        var lab = LabDefinition.load(labPath());
        Path changes = temporary.resolve("changes");
        Path source = changes.resolve("src/main/java/bfl/lab/OrderService.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "// first snapshot");
        Path state = Files.createDirectory(temporary.resolve("state"));
        UUID attempt = UUID.randomUUID();
        var workspace = ProjectWorkspace.prepare(lab, changes, state, attempt);
        Files.writeString(source, "// later edit");
        assertEquals("// first snapshot", Files.readString(workspace.path().resolve("src/main/java/bfl/lab/OrderService.java")));
        assertEquals(1, workspace.changedFiles());
        workspace.remove(state, attempt);
        assertFalse(Files.exists(workspace.path()));
    }

    @Test void rejectsSymlinksRatherThanReadingOutsideTheReplacementTree() throws Exception {
        var lab = LabDefinition.load(labPath());
        Path changes = Files.createDirectory(temporary.resolve("changes"));
        Path outside = temporary.resolve("outside.java");
        Files.writeString(outside, "// outside input");
        Files.createSymbolicLink(changes.resolve("Main.java"), outside);
        assertThrows(IllegalArgumentException.class,
                () -> ProjectWorkspace.prepare(lab, changes, temporary, UUID.randomUUID()));
    }
}
