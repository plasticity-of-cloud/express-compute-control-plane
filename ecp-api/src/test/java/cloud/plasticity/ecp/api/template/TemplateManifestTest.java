package cloud.plasticity.ecp.api.template;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TemplateManifestTest {

    @Test
    void acceptsPrebakedTemplateWithoutSnapshot() {
        TemplateManifest manifest = new TemplateManifest(
                "k3s-1.36-arm64-20261225",
                TemplateMode.PREBAKED_FAST,
                "k3s",
                "1.36",
                "arm64",
                "2.0.2",
                "ami-0123456789abcdef0",
                null,
                "a".repeat(64),
                1,
                Instant.parse("2026-12-25T00:00:00Z"));

        assertEquals(TemplateMode.PREBAKED_FAST, manifest.mode());
        assertEquals("arm64", manifest.architecture());
    }

    @Test
    void requiresSnapshotForSqliteMode() {
        assertThrows(IllegalArgumentException.class, () -> new TemplateManifest(
                "k3s-sqlite-1",
                TemplateMode.SQLITE_SNAPSHOT,
                "k3s",
                "1.36",
                "arm64",
                "2.0.2",
                "ami-0123456789abcdef0",
                null,
                "a".repeat(64),
                1,
                Instant.now()));
    }

    @Test
    void rejectsInvalidDigestAndArchitecture() {
        assertThrows(IllegalArgumentException.class, () -> new TemplateManifest(
                "id", TemplateMode.PREBAKED_FAST, "k3s", "1.36", "arm64", "2.0.2",
                "ami-0123456789abcdef0", null, "not-a-digest", 1, Instant.now()));
        assertThrows(IllegalArgumentException.class, () -> new TemplateManifest(
                "id", TemplateMode.PREBAKED_FAST, "k3s", "1.36", "mips", "2.0.2",
                "ami-0123456789abcdef0", null, "a".repeat(64), 1, Instant.now()));
    }

    @Test
    void parsesModeCaseInsensitively() {
        assertEquals(TemplateMode.PREBAKED_FAST, TemplateMode.fromString("prebaked-fast"));
        assertEquals(TemplateMode.DISABLED, TemplateMode.fromString(null));
        assertThrows(IllegalArgumentException.class, () -> TemplateMode.fromString("unknown"));
    }
}
