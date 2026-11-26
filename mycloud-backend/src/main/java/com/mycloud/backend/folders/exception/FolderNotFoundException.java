package com.mycloud.backend.folders.exception;

public class FolderNotFoundException extends RuntimeException {
    public FolderNotFoundException() {
        super("Thư mục không tồn tại");
    }
}
