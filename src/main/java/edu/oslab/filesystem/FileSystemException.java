package edu.oslab.filesystem;

import org.springframework.http.HttpStatus;

public class FileSystemException extends RuntimeException {
    private final HttpStatus status;

    public FileSystemException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
