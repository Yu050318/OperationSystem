package edu.oslab.filesystem;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class DiskFileSystem {
    public static final int BLOCK_COUNT = 128;
    public static final int BLOCK_SIZE = 64;
    public static final int DIRECTORY_ENTRY_SIZE = 8;
    public static final int ENTRIES_PER_BLOCK = BLOCK_SIZE / DIRECTORY_ENTRY_SIZE;
    private static final int FAT_BLOCKS = 2;
    private static final int ROOT_BLOCK = 2;
    private static final int END = 255;
    private static final int BAD = 254;
    private static final int EOF = '#';
    private static final int READ_ONLY = 1;
    private static final int SYSTEM = 2;
    private static final int NORMAL = 4;
    private static final int DIRECTORY = 8;
    private static final int OPEN_LIMIT = 5;

    private final Path diskPath;
    private final byte[] disk = new byte[BLOCK_COUNT * BLOCK_SIZE];
    private final Map<String, OpenFile> openFiles = new LinkedHashMap<>();

    public DiskFileSystem(@Value("${os.disk.path:data/disk}") Path diskPath) {
        this.diskPath = diskPath;
        loadOrFormat();
    }

    public synchronized List<Map<String, Object>> tree() {
        return List.of(treeNode("/", ROOT_BLOCK));
    }

    public synchronized List<Map<String, Object>> entries(String path) {
        int block = directoryBlock(path);
        return directoryEntries(block).stream().map(entry -> Map.<String, Object>of(
                "name", entry.name(), "path", join(path, entry.name()), "directory", entry.isDirectory(),
                "attribute", entry.attribute(), "readOnly", entry.readOnly(),
                "size", entry.isDirectory() ? 0 : fileSize(entry.startBlock()),
                "startBlock", entry.startBlock(), "lengthBlocks", entry.lengthBlocks(),
                "open", openFiles.containsKey(handleKey(join(path, entry.name()))),
                "openMode", openFiles.containsKey(handleKey(join(path, entry.name())))
                        ? openFiles.get(handleKey(join(path, entry.name()))).mode() : ""
        )).toList();
    }

    public synchronized Map<String, Object> blocks() {
        Map<Integer, String> owners = new HashMap<>();
        owners.put(0, "FAT");
        owners.put(1, "FAT");
        markDirectory(ROOT_BLOCK, "/", owners);
        List<Map<String, Object>> result = new ArrayList<>(BLOCK_COUNT);
        for (int i = 0; i < BLOCK_COUNT; i++) {
            int value = fat(i);
            String state = i == 23 || i == 49 ? "bad" : i < FAT_BLOCKS || i == ROOT_BLOCK ? "system" : value == 0 ? "free" : "used";
            result.add(Map.of("block", i, "state", state, "owner", owners.getOrDefault(i, ""), "fatNext", value));
        }
        long used = result.stream().filter(b -> !b.get("state").equals("free")).count();
        return Map.of("blockCount", BLOCK_COUNT, "blockSize", BLOCK_SIZE, "usedBlocks", used,
                "freeBlocks", BLOCK_COUNT - used, "badBlocks", 2, "openFiles", openFiles.size(),
                "openFileLimit", OPEN_LIMIT, "blocks", result);
    }

    public synchronized Map<String, Object> operate(OperationRequest request) {
        if (request == null || request.operation() == null) badRequest("operation is required");
        String operation = request.operation().toLowerCase();
        Object data = switch (operation) {
            case "mkdir" -> { mkdir(requiredPath(request.path())); yield null; }
            case "list" -> entries(requiredPath(request.path()));
            case "rmdir" -> { removeDirectory(requiredPath(request.path())); yield null; }
            case "create" -> { create(requiredPath(request.path())); yield null; }
            case "open" -> { open(requiredPath(request.path()), request.mode()); yield null; }
            case "read" -> read(requiredPath(request.path()), request.length() == null ? BLOCK_SIZE : request.length());
            case "write" -> { write(requiredPath(request.path()), request.content()); yield null; }
            case "close" -> { close(requiredPath(request.path())); yield null; }
            case "delete" -> { delete(requiredPath(request.path())); yield null; }
            case "type" -> type(requiredPath(request.path()));
            case "change" -> { changeAttribute(requiredPath(request.path()), request.attribute()); yield null; }
            default -> throw new FileSystemException(HttpStatus.BAD_REQUEST, "Unknown operation: " + operation);
        };
        persist();
        return Map.of("operation", operation, "data", data == null ? "" : data);
    }

    private void mkdir(String path) {
        PathParts parts = parentAndName(path);
        int parent = directoryBlock(parts.parent());
        validateName(parts.name(), true);
        if (findEntry(parent, parts.name()) != null) conflict("Entry already exists: " + path);
        requireFreeBlocks(hasEmptySlot(parent) ? 1 : 2);
        Entry slot = emptySlot(parent);
        int start = allocate();
        initDirectoryBlock(start);
        writeEntry(slot, new Entry(parts.name(), DIRECTORY, start, 0));
    }

    private void create(String path) {
        PathParts parts = parentAndName(path);
        int parent = directoryBlock(parts.parent());
        Name name = parseFileName(parts.name());
        if (findEntry(parent, parts.name()) != null) conflict("Entry already exists: " + path);
        ensureOpenCapacity();
        requireFreeBlocks(hasEmptySlot(parent) ? 1 : 2);
        Entry slot = emptySlot(parent);
        int start = allocate();
        writeBlockByte(start, 0, EOF);
        writeEntry(slot, new Entry(name.value(), NORMAL, start, 1));
        openFiles.put(handleKey(path), new OpenFile(start, "write", 0, start, 0));
    }

    private void open(String path, String mode) {
        if (mode == null || !(mode.equalsIgnoreCase("read") || mode.equalsIgnoreCase("write"))) badRequest("mode must be read or write");
        int parent = parentBlockForFile(path);
        Entry entry = requireFile(parent, leaf(path));
        String key = handleKey(path);
        if (openFiles.containsKey(key)) {
            if (!openFiles.get(key).mode().equalsIgnoreCase(mode)) conflict("File is already open in another mode");
            return;
        }
        ensureOpenCapacity();
        if (mode.equalsIgnoreCase("write") && entry.readOnly()) forbidden("Read-only file cannot be opened for writing");
        Cursor cursor = mode.equalsIgnoreCase("write") ? endCursor(entry.startBlock()) : new Cursor(entry.startBlock(), 0);
        openFiles.put(key, new OpenFile(entry.startBlock(), mode.toLowerCase(), 0, cursor.block(), cursor.offset()));
    }

    private String read(String path, int length) {
        if (length < 0 || length > BLOCK_COUNT * BLOCK_SIZE) badRequest("length is out of range");
        String key = handleKey(path);
        OpenFile open = openFiles.get(key);
        if (open == null) { this.open(path, "read"); open = openFiles.get(key); }
        if (!open.mode().equals("read")) forbidden("File is not open for reading");
        byte[] out = new byte[length];
        int count = 0;
        int block = open.cursorBlock();
        int offset = open.cursorOffset();
        for (int i = 0; i < length; i++) {
            int value = readBlockByte(block, offset);
            if (value == EOF) break;
            out[count++] = (byte) value;
            offset++;
            if (offset == BLOCK_SIZE) { block = nextBlock(block); offset = 0; }
        }
        openFiles.put(key, new OpenFile(open.block(), open.mode(), open.position() + count, block, offset));
        return new String(out, 0, count, StandardCharsets.UTF_8);
    }

    private void write(String path, String content) {
        if (content == null) badRequest("content is required");
        String key = handleKey(path);
        OpenFile open = openFiles.get(key);
        if (open == null) { this.open(path, "write"); open = openFiles.get(key); }
        if (!open.mode().equals("write")) forbidden("File is not open for writing");
        int bytesToWrite = content.getBytes(StandardCharsets.UTF_8).length;
        if ((long) bytesToWrite + 1 > BLOCK_SIZE - open.cursorOffset() + (long) freeBlockCount() * BLOCK_SIZE) {
            throw new FileSystemException(HttpStatus.INSUFFICIENT_STORAGE, "Not enough disk space for this write");
        }
        int block = open.cursorBlock();
        int offset = open.cursorOffset();
        for (byte value : content.getBytes(StandardCharsets.UTF_8)) {
            if (offset == BLOCK_SIZE) { block = ensureNextBlock(block); offset = 0; }
            writeBlockByte(block, offset++, value & 0xff);
        }
        if (offset == BLOCK_SIZE) { block = ensureNextBlock(block); offset = 0; }
        writeBlockByte(block, offset, EOF);
        openFiles.put(key, new OpenFile(open.block(), open.mode(), open.position() + bytesToWrite, block, offset));
        updateFileLength(path);
    }

    private void close(String path) {
        OpenFile open = openFiles.remove(handleKey(path));
        if (open == null) return;
        if (open.mode().equals("write")) updateFileLength(path);
    }

    private String type(String path) {
        int parent = parentBlockForFile(path);
        Entry entry = requireFile(parent, leaf(path));
        if (openFiles.containsKey(handleKey(path))) conflict("Close the file before displaying it");
        return readContent(entry.startBlock());
    }

    private void delete(String path) {
        int parent = parentBlockForFile(path);
        Entry entry = requireFile(parent, leaf(path));
        if (openFiles.containsKey(handleKey(path))) conflict("Close the file before deleting it");
        clearEntry(findEntry(parent, leaf(path)));
        freeChain(entry.startBlock());
    }

    private void removeDirectory(String path) {
        if (isRoot(path)) forbidden("Root directory cannot be removed");
        int parent = directoryBlock(parentPath(path));
        Entry entry = findEntry(parent, leaf(path));
        if (entry == null || !entry.isDirectory()) notFound("Directory not found: " + path);
        if (!directoryEntries(entry.startBlock()).isEmpty()) conflict("Directory is not empty");
        clearEntry(findEntry(parent, leaf(path)));
        freeChain(entry.startBlock());
    }

    private void changeAttribute(String path, Integer attribute) {
        if (attribute == null || attribute < 0 || attribute > 7) badRequest("attribute must be between 0 and 7");
        int parent = parentBlockForFile(path);
        Entry entry = requireFile(parent, leaf(path));
        if (openFiles.containsKey(handleKey(path))) conflict("Close the file before changing its attribute");
        Entry existing = findEntry(parent, leaf(path));
        writeEntry(existing, new Entry(entry.name(), attribute, entry.startBlock(), entry.lengthBlocks()));
    }

    private Map<String, Object> treeNode(String name, int start) {
        List<Map<String, Object>> children = new ArrayList<>();
        for (Entry entry : directoryEntries(start)) {
            if (entry.isDirectory()) children.add(treeNode(entry.name(), entry.startBlock()));
            else children.add(Map.of("name", entry.name(), "directory", false, "attribute", entry.attribute()));
        }
        return Map.of("name", name, "directory", true, "children", children);
    }

    private void markDirectory(int start, String path, Map<Integer, String> owners) {
        int block = start;
        while (true) {
            owners.put(block, "directory " + path);
            for (Entry entry : directoryEntriesInBlock(block)) {
                if (entry.isDirectory()) markDirectory(entry.startBlock(), join(path, entry.name()), owners);
                else {
                    int fileBlock = entry.startBlock();
                    while (true) {
                        owners.put(fileBlock, "file " + join(path, entry.name()));
                        if (fat(fileBlock) == END) break;
                        fileBlock = fat(fileBlock);
                    }
                }
            }
            if (fat(block) == END) return;
            block = fat(block);
        }
    }

    private int directoryBlock(String path) {
        if (isRoot(path)) return ROOT_BLOCK;
        int current = ROOT_BLOCK;
        for (String part : pathParts(path)) {
            Entry entry = findEntry(current, part);
            if (entry == null || !entry.isDirectory()) notFound("Directory not found: " + path);
            current = entry.startBlock();
        }
        return current;
    }

    private int parentBlockForFile(String path) {
        PathParts parts = parentAndName(path);
        return directoryBlock(parts.parent());
    }

    private List<Entry> directoryEntries(int start) {
        List<Entry> entries = new ArrayList<>();
        for (int block : chain(start)) entries.addAll(directoryEntriesInBlock(block));
        return entries;
    }

    private List<Entry> directoryEntriesInBlock(int block) {
        List<Entry> entries = new ArrayList<>();
        for (int slot = 0; slot < ENTRIES_PER_BLOCK; slot++) {
            Entry entry = readEntry(block, slot);
            if (entry != null) entries.add(entry);
        }
        return entries;
    }

    private Entry findEntry(int start, String name) {
        for (int block : chain(start)) for (int slot = 0; slot < ENTRIES_PER_BLOCK; slot++) {
            Entry entry = readEntry(block, slot);
            if (entry != null && entry.name().equalsIgnoreCase(name)) return entry.withLocation(block, slot);
        }
        return null;
    }

    private Entry emptySlot(int start) {
        for (int block : chain(start)) for (int slot = 0; slot < ENTRIES_PER_BLOCK; slot++) {
            if (readEntry(block, slot) == null) return new Entry("", 0, 0, 0, block, slot);
        }
        int last = lastBlock(start);
        int next = allocate();
        setFat(last, next);
        setFat(next, END);
        initDirectoryBlock(next);
        return new Entry("", 0, 0, 0, next, 0);
    }

    private boolean hasEmptySlot(int start) {
        for (int block : chain(start)) for (int slot = 0; slot < ENTRIES_PER_BLOCK; slot++) if (readEntry(block, slot) == null) return true;
        return false;
    }

    private int freeBlockCount() {
        int count = 0;
        for (int i = 3; i < BLOCK_COUNT; i++) if (fat(i) == 0) count++;
        return count;
    }

    private void requireFreeBlocks(int count) {
        if (freeBlockCount() < count) throw new FileSystemException(HttpStatus.INSUFFICIENT_STORAGE, "No free disk blocks");
    }

    private Entry requireFile(int parent, String name) {
        Entry entry = findEntry(parent, name);
        if (entry == null || entry.isDirectory()) notFound("File not found: " + name);
        return entry;
    }

    private void writeEntry(Entry slot, Entry entry) {
        int offset = slot.block() * BLOCK_SIZE + slot.slot() * DIRECTORY_ENTRY_SIZE;
        Arrays.fill(disk, offset, offset + DIRECTORY_ENTRY_SIZE, (byte) ' ');
        String base = entry.name();
        String extension = "";
        if (!entry.isDirectory() && base.contains(".")) {
            int dot = base.lastIndexOf('.');
            extension = base.substring(dot + 1);
            base = base.substring(0, dot);
        }
        putAscii(offset, base, 3);
        putAscii(offset + 3, extension, 2);
        disk[offset + 5] = (byte) entry.attribute();
        disk[offset + 6] = (byte) entry.startBlock();
        disk[offset + 7] = (byte) entry.lengthBlocks();
    }

    private Entry readEntry(int block, int slot) {
        int offset = block * BLOCK_SIZE + slot * DIRECTORY_ENTRY_SIZE;
        if (disk[offset] == '$') return null;
        String base = readAscii(offset, 3);
        String extension = readAscii(offset + 3, 2);
        String name = extension.isBlank() ? base : base + "." + extension;
        return new Entry(name, disk[offset + 5] & 0xff, disk[offset + 6] & 0xff, disk[offset + 7] & 0xff, block, slot);
    }

    private void clearEntry(Entry entry) {
        int offset = entry.block() * BLOCK_SIZE + entry.slot() * DIRECTORY_ENTRY_SIZE;
        disk[offset] = '$';
        Arrays.fill(disk, offset + 1, offset + DIRECTORY_ENTRY_SIZE, (byte) ' ');
    }

    private void initDirectoryBlock(int block) {
        for (int slot = 0; slot < ENTRIES_PER_BLOCK; slot++) clearEntry(new Entry("", 0, 0, 0, block, slot));
        setFat(block, END);
    }

    private int allocate() {
        for (int i = 3; i < BLOCK_COUNT; i++) if (fat(i) == 0) { setFat(i, END); Arrays.fill(disk, i * BLOCK_SIZE, (i + 1) * BLOCK_SIZE, (byte) 0); return i; }
        throw new FileSystemException(HttpStatus.INSUFFICIENT_STORAGE, "No free disk blocks");
    }

    private int ensureNextBlock(int block) {
        if (fat(block) != END) return fat(block);
        int next = allocate();
        setFat(block, next);
        return next;
    }

    private void freeChain(int start) {
        for (int block : chain(start)) { setFat(block, 0); Arrays.fill(disk, block * BLOCK_SIZE, (block + 1) * BLOCK_SIZE, (byte) 0); }
    }

    private List<Integer> chain(int start) {
        List<Integer> result = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        int block = start;
        while (block >= 0 && block < BLOCK_COUNT && seen.add(block)) {
            result.add(block);
            int next = fat(block);
            if (next == END || next == 0 || next == BAD) break;
            block = next;
        }
        return result;
    }

    private int lastBlock(int start) { List<Integer> blocks = chain(start); return blocks.get(blocks.size() - 1); }
    private int nextBlock(int block) { int next = fat(block); if (next == END) return block; return next; }

    private Cursor endCursor(int start) {
        int block = start;
        while (true) {
            for (int offset = 0; offset < BLOCK_SIZE; offset++) if (readBlockByte(block, offset) == EOF) return new Cursor(block, offset);
            int next = fat(block);
            if (next == END) return new Cursor(block, BLOCK_SIZE);
            block = next;
        }
    }

    private String readContent(int start) {
        byte[] result = new byte[BLOCK_COUNT * BLOCK_SIZE];
        int count = 0;
        for (int block : chain(start)) for (int i = 0; i < BLOCK_SIZE; i++) {
            int value = readBlockByte(block, i);
            if (value == EOF) return new String(result, 0, count, StandardCharsets.UTF_8);
            if (value != 0) result[count++] = (byte) value;
        }
        return new String(result, 0, count, StandardCharsets.UTF_8);
    }

    private int fileSize(int start) { return readContent(start).getBytes(StandardCharsets.UTF_8).length; }

    private void updateFileLength(String path) {
        PathParts parts = parentAndName(path);
        int parent = directoryBlock(parts.parent());
        Entry entry = requireFile(parent, parts.name());
        int blockCount = chain(entry.startBlock()).size();
        writeEntry(entry, new Entry(entry.name(), entry.attribute(), entry.startBlock(), Math.min(blockCount, 255), entry.block(), entry.slot()));
    }

    private void setFat(int block, int value) { disk[block] = (byte) value; }
    private int fat(int block) { return disk[block] & 0xff; }
    private int readBlockByte(int block, int offset) { return disk[block * BLOCK_SIZE + offset] & 0xff; }
    private void writeBlockByte(int block, int offset, int value) { disk[block * BLOCK_SIZE + offset] = (byte) value; }
    private void putAscii(int offset, String text, int width) { byte[] value = text.getBytes(StandardCharsets.US_ASCII); System.arraycopy(value, 0, disk, offset, Math.min(width, value.length)); }
    private String readAscii(int offset, int width) { return new String(disk, offset, width, StandardCharsets.US_ASCII).trim(); }

    private void loadOrFormat() {
        try {
            if (Files.exists(diskPath) && Files.size(diskPath) == disk.length) {
                byte[] bytes = Files.readAllBytes(diskPath);
                System.arraycopy(bytes, 0, disk, 0, disk.length);
                return;
            }
            format();
            persist();
        } catch (IOException e) { throw new IllegalStateException("Cannot load simulated disk: " + diskPath, e); }
    }

    private void format() {
        Arrays.fill(disk, (byte) 0);
        setFat(0, BAD);
        setFat(1, BAD);
        setFat(ROOT_BLOCK, END);
        setFat(23, BAD);
        setFat(49, BAD);
        initDirectoryBlock(ROOT_BLOCK);
    }

    private void persist() {
        try {
            Path parent = diskPath.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Path temporary = diskPath.resolveSibling(diskPath.getFileName() + ".tmp");
            Files.write(temporary, disk);
            try { Files.move(temporary, diskPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
            catch (IOException ignored) { Files.move(temporary, diskPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException e) { throw new IllegalStateException("Cannot persist simulated disk: " + diskPath, e); }
    }

    private void ensureOpenCapacity() {
        if (openFiles.size() >= OPEN_LIMIT) throw new FileSystemException(HttpStatus.CONFLICT, "At most 5 files may be open");
    }

    private static PathParts parentAndName(String path) {
        String normalized = normalize(path);
        if (normalized.equals("/")) badRequest("Root is not a file path");
        int slash = normalized.lastIndexOf('/');
        return new PathParts(slash == 0 ? "/" : normalized.substring(0, slash), normalized.substring(slash + 1));
    }

    private static String normalize(String path) {
        if (path == null || path.isBlank()) badRequest("path is required");
        String normalized = path.trim().replace('\\', '/');
        if (!normalized.startsWith("/")) badRequest("Only absolute paths are supported");
        if (normalized.contains("//") || normalized.endsWith("/" ) && !normalized.equals("/")) normalized = normalized.replaceAll("/+", "/").replaceAll("/$", "");
        for (String part : normalized.split("/")) if (part.equals(".") || part.equals("..")) badRequest("Relative path segments are not allowed");
        return normalized;
    }

    private static List<String> pathParts(String path) {
        String normalized = normalize(path);
        if (normalized.equals("/")) return List.of();
        return Arrays.stream(normalized.substring(1).split("/")).toList();
    }

    private static String parentPath(String path) { return parentAndName(path).parent(); }
    private static String leaf(String path) { return parentAndName(path).name(); }
    private static boolean isRoot(String path) { return normalize(path).equals("/"); }
    private static String join(String parent, String name) { return parent.equals("/") ? "/" + name : parent + "/" + name; }
    private static String requiredPath(String path) { return normalize(path); }
    private static String handleKey(String path) { return normalize(path).toLowerCase(Locale.ROOT); }

    private static Name parseFileName(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) badRequest("File name must include a 1-2 character extension");
        String base = name.substring(0, dot);
        String extension = name.substring(dot + 1);
        validatePart(base, 3);
        validatePart(extension, 2);
        return new Name(base + "." + extension);
    }

    private static void validateName(String name, boolean directory) {
        if (directory) validatePart(name, 3);
        else parseFileName(name);
    }

    private static void validatePart(String value, int max) {
        if (value.isBlank() || value.length() > max || !value.matches("[A-Za-z0-9_!-]+")) badRequest("Names must use 1-" + max + " ASCII letters, digits, _ ! or -");
    }

    private static void badRequest(String message) { throw new FileSystemException(HttpStatus.BAD_REQUEST, message); }
    private static void notFound(String message) { throw new FileSystemException(HttpStatus.NOT_FOUND, message); }
    private static void conflict(String message) { throw new FileSystemException(HttpStatus.CONFLICT, message); }
    private static void forbidden(String message) { throw new FileSystemException(HttpStatus.FORBIDDEN, message); }

    public record OperationRequest(String operation, String path, String mode, Integer length, String content, Integer attribute) { }
    private record PathParts(String parent, String name) { }
    private record Name(String value) { }
    private record Cursor(int block, int offset) { }
    private record OpenFile(int block, String mode, int position, int cursorBlock, int cursorOffset) { }
    private record Entry(String name, int attribute, int startBlock, int lengthBlocks, int block, int slot) {
        Entry(String name, int attribute, int startBlock, int lengthBlocks) { this(name, attribute, startBlock, lengthBlocks, -1, -1); }
        boolean isDirectory() { return (attribute & DIRECTORY) != 0; }
        boolean readOnly() { return (attribute & READ_ONLY) != 0; }
        Entry withLocation(int block, int slot) { return new Entry(name, attribute, startBlock, lengthBlocks, block, slot); }
    }
}
