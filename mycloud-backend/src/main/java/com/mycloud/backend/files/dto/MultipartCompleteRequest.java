package com.mycloud.backend.files.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record MultipartCompleteRequest(
        @NotEmpty @Size(max = 10_000) List<@NotNull @Valid Part> parts
) {
    public record Part(@NotNull @Positive Integer partNumber, @NotBlank String etag) {
    }
}
