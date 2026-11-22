package com.mycloud.backend.files.exception;

public class UploadUrlSigningException extends RuntimeException {
    public UploadUrlSigningException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
