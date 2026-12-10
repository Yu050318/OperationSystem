package edu.oslab.filesystem;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.ResponseEntity;

import java.util.Map;

@RestController
@RequestMapping("/api/fs")
public class FileSystemController {
    private final DiskFileSystem fileSystem;

    public FileSystemController(DiskFileSystem fileSystem) {
        this.fileSystem = fileSystem;
    }

    @GetMapping("/tree")
    public Object tree() {
        return fileSystem.tree();
    }

    @GetMapping("/entries")
    public Object entries(@RequestParam(defaultValue = "/") String path) {
        return fileSystem.entries(path);
    }

    @GetMapping("/blocks")
    public Object blocks() {
        return fileSystem.blocks();
    }

    @PostMapping("/operations")
    public Object operate(@RequestBody DiskFileSystem.OperationRequest request) {
        return fileSystem.operate(request);
    }
}

@RestControllerAdvice
class FileSystemErrorHandler {
    @ExceptionHandler(FileSystemException.class)
    public ResponseEntity<Map<String, String>> handle(FileSystemException exception) {
        return ResponseEntity.status(exception.getStatus()).body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleStorage(IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", exception.getMessage()));
    }
}
