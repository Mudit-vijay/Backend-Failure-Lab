package io.github.muditvijay.bfl.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class LabManifestTest {
    @TempDir Path temporary;

    private String yaml() throws Exception {
        return Files.readString(ProjectWorkspaceTest.labPath().resolve("lab.yaml"));
    }

    private Path configuredLab(String manifest) throws Exception {
        var base = LabDefinition.load(ProjectWorkspaceTest.labPath());
        Path root = Files.createDirectory(temporary.resolve("lab"));
        Files.writeString(root.resolve("lab.yaml"), manifest);
        for (var entry : base.baseFiles().entrySet()) {
            Path file = root.resolve("base").resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue());
        }
        return root;
    }

    @Test void supportsMoreThanTwoApprovedFilesWithoutChangingWorkerCode() throws Exception {
        String manifest = yaml().replace("  - src/main/java/bfl/lab/IdempotencyStore.java",
                "  - src/main/java/bfl/lab/IdempotencyStore.java\n  - src/main/java/bfl/lab/StoredRequest.java");
        LabDefinition lab = LabDefinition.load(configuredLab(manifest));
        assertEquals(3, lab.editablePaths().size());
        var assembled = ProjectWorkspace.assemble(lab, Map.of(
                "src/main/java/bfl/lab/OrderService.java", "// first change",
                "src/main/java/bfl/lab/IdempotencyStore.java", "// second change",
                "src/main/java/bfl/lab/StoredRequest.java", "// third change"));
        assertEquals("// third change", assembled.get("src/main/java/bfl/lab/StoredRequest.java"));
        assertEquals(lab.baseFiles().get("pom.xml"), assembled.get("pom.xml"));
    }

    @Test void smallConfiguredLimitIsEnforcedDuringAssembly() throws Exception {
        String manifest = yaml().replace("maxFileBytes: 65536", "maxFileBytes: 10")
                .replace("maxSubmissionBytes: 131072", "maxSubmissionBytes: 15");
        LabDefinition lab = LabDefinition.load(configuredLab(manifest));
        assertThrows(IllegalArgumentException.class, () -> ProjectWorkspace.assemble(lab,
                Map.of("src/main/java/bfl/lab/OrderService.java", "x".repeat(11))));
        assertThrows(IllegalArgumentException.class, () -> ProjectWorkspace.assemble(lab,
                Map.of("src/main/java/bfl/lab/OrderService.java", "x".repeat(8),
                       "src/main/java/bfl/lab/IdempotencyStore.java", "x".repeat(8))));
    }

    @Test void filesystemReaderUsesConfiguredLimitInsteadOfTheOld64KiBCap() throws Exception {
        String manifest = yaml().replace("maxFileBytes: 65536", "maxFileBytes: 131072")
                .replace("maxSubmissionBytes: 131072", "maxSubmissionBytes: 262144");
        LabDefinition lab = LabDefinition.load(configuredLab(manifest));
        Path changes = temporary.resolve("changes");
        Path source = changes.resolve("src/main/java/bfl/lab/OrderService.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "x".repeat(70_000));
        Path state = Files.createDirectory(temporary.resolve("state"));
        UUID attempt = UUID.randomUUID();
        var workspace = ProjectWorkspace.prepare(lab, changes, state, attempt);
        assertEquals(70_000, Files.size(workspace.path().resolve("src/main/java/bfl/lab/OrderService.java")));
        workspace.remove(state, attempt);
    }

    @Test void rejectsDuplicateFieldsAndDuplicateEditablePaths() throws Exception {
        String original = yaml();
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original + "schemaVersion: 1\n"));
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original.replace("  - src/main/java/bfl/lab/IdempotencyStore.java",
                "  - src/main/java/bfl/lab/OrderService.java")));
    }

    @Test void rejectsUnsafeTagsCollectionAliasesAndMultipleDocuments() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse("!!java.net.URL ['https://example.invalid']"));
        String alias = yaml().replace("editableFiles:", "editableFiles: &files").replace("limits:\n", "limits: *files\nignored:\n");
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(alias));
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(yaml() + "---\nschemaVersion: 1\n"));
    }

    @Test void rejectsUnknownMissingAndIncorrectlyTypedFields() throws Exception {
        String original = yaml();
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original + "unexpected: true\n"));
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original.replace("schemaVersion: 1\n", "")));
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original.replace("maxFileBytes: 65536", "maxFileBytes: '65536'")));
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original.replace("maxFileBytes: 65536", "maxFileBytes: true")));
    }

    @Test void rejectsUnsafeOrImpossibleLimitsAndUnsupportedAssessment() throws Exception {
        String original = yaml();
        for (String value : new String[]{"0", "-1", "1048577", "99999999999999999999999"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> LabManifest.parse(original.replace("maxFileBytes: 65536", "maxFileBytes: " + value)));
        }
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original.replace("maxSubmissionBytes: 131072", "maxSubmissionBytes: 1")));
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original.replace("spring-idempotency\n", "unknown-grader\n")));
    }

    @Test void aManifestCannotMakeBuildFilesOrMissingSourcesEditable() throws Exception {
        String original = yaml();
        assertThrows(IllegalArgumentException.class, () -> LabManifest.parse(original.replace("src/main/java/bfl/lab/OrderService.java", "pom.xml")));
        Path root = configuredLab(original.replace("src/main/java/bfl/lab/OrderService.java", "src/main/java/bfl/lab/Missing.java"));
        assertThrows(IllegalArgumentException.class, () -> LabDefinition.load(root));
    }

    @Test void policyChangesHaveADifferentConfigurationIdentityWithoutChangingTheBase() throws Exception {
        LabDefinition original = LabDefinition.load(ProjectWorkspaceTest.labPath());
        LabDefinition modified = LabDefinition.load(configuredLab(yaml().replace("maxSubmissionBytes: 131072", "maxSubmissionBytes: 262144")));
        assertEquals(original.baseSha256(), modified.baseSha256());
        assertNotEquals(original.configurationSha256(), modified.configurationSha256());
    }
}
