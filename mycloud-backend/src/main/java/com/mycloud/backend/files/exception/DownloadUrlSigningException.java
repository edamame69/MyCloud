package com.mycloud.backend.files.exception;

public class DownloadUrlSigningException extends RuntimeException {
    public DownloadUrlSigningException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
