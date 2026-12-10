package edu.oslab.filesystem;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.UUID;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DiskFileSystemTest {
    private final Path tempDir = Path.of("target", "test-disks", UUID.randomUUID().toString());

    @Test
    void allocatesAndPersistsFilesAndGrowingDirectories() {
        Path image = tempDir.resolve("disk");
        DiskFileSystem fs = new DiskFileSystem(image);
        fs.operate(command("mkdir", "/doc"));
        for (int i = 0; i < 9; i++) {
            fs.operate(command("create", "/doc/f" + i + ".tx"));
            fs.operate(command("write", "/doc/f" + i + ".tx", "content" + i));
            fs.operate(command("close", "/doc/f" + i + ".tx"));
        }

        DiskFileSystem reopened = new DiskFileSystem(image);
        assertEquals(9, reopened.entries("/doc").size());
        assertEquals("content8", reopened.operate(command("type", "/doc/f8.tx")).get("data"));
        assertEquals(8192, image.toFile().length());
    }

    @Test
    void enforcesReadOnlyAndDirectoryRemovalRules() {
        DiskFileSystem fs = new DiskFileSystem(tempDir.resolve("disk"));
        fs.operate(command("mkdir", "/abc"));
        fs.operate(command("create", "/abc/a.tx"));
        fs.operate(command("write", "/abc/a.tx", "x"));
        fs.operate(command("close", "/abc/a.tx"));
        fs.operate(attribute("/abc/a.tx", 1));

        assertThrows(FileSystemException.class, () -> fs.operate(command("open", "/abc/a.tx", "write")));
        assertThrows(FileSystemException.class, () -> fs.operate(command("rmdir", "/abc")));
    }

    @Test
    void roundTripsUtf8AcrossDiskBlocks() {
        Path image = tempDir.resolve("utf8-disk");
        DiskFileSystem fs = new DiskFileSystem(image);
        fs.operate(command("create", "/cn.tx"));
        String content = "操作系统".repeat(24) + "END";
        fs.operate(command("write", "/cn.tx", content));
        fs.operate(command("close", "/cn.tx"));

        DiskFileSystem reopened = new DiskFileSystem(image);
        assertEquals(content, reopened.operate(command("type", "/cn.tx")).get("data"));
    }

    @Test
    void marksBadBlocksAndRejectsRemovingRoot() {
        DiskFileSystem fs = new DiskFileSystem(tempDir.resolve("disk"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) fs.blocks().get("blocks");
        assertEquals("bad", blocks.get(23).get("state"));
        assertEquals("bad", blocks.get(49).get("state"));
        assertThrows(FileSystemException.class, () -> fs.operate(command("rmdir", "/")));
    }

    private static DiskFileSystem.OperationRequest command(String operation, String path) {
        return new DiskFileSystem.OperationRequest(operation, path, null, null, null, null);
    }

    private static DiskFileSystem.OperationRequest command(String operation, String path, String value) {
        if (operation.equals("write")) return new DiskFileSystem.OperationRequest(operation, path, null, null, value, null);
        return new DiskFileSystem.OperationRequest(operation, path, value, null, null, null);
    }

    private static DiskFileSystem.OperationRequest attribute(String path, int value) {
        return new DiskFileSystem.OperationRequest("change", path, null, null, null, value);
    }
}
