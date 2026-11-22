package com.mycloud.backend.files.exception;

import com.mycloud.backend.files.dto.FileErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class FileExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(FileExceptionHandler.class);

    @ExceptionHandler(UploadUrlSigningException.class)
    public ResponseEntity<FileErrorResponse> handleUploadUrlSigning(UploadUrlSigningException exception) {
        LOG.error("Upload URL signing failed: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new FileErrorResponse("Không thể tạo URL tải lên"));
    }

    @ExceptionHandler(DownloadUrlSigningException.class)
    public ResponseEntity<FileErrorResponse> handleDownloadUrlSigning(DownloadUrlSigningException exception) {
        LOG.error("Download URL signing failed: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new FileErrorResponse("Không thể tạo URL tải xuống"));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<FileErrorResponse> handleFileUpdateConflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new FileErrorResponse("Trạng thái file đã thay đổi. Vui lòng tải lại thông tin file"));
    }

    @ExceptionHandler(FileMetadataNotFoundException.class)
    public ResponseEntity<FileErrorResponse> handleNotFound(FileMetadataNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new FileErrorResponse(exception.getMessage()));
    }

    @ExceptionHandler(FileFolderNotFoundException.class)
    public ResponseEntity<FileErrorResponse> handleFolderNotFound(FileFolderNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new FileErrorResponse(exception.getMessage()));
    }
}
