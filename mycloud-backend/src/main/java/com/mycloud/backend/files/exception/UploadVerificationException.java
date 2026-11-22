package com.mycloud.backend.files.exception;

public class UploadVerificationException extends RuntimeException {
    public UploadVerificationException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
