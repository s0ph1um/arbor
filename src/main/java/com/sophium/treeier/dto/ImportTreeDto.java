package com.sophium.treeier.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ImportTreeDto {

    @NotBlank(message = "Title is required")
    @Size(max = 255, message = "Tree title must be at most 255 characters")
    private String title;

    @Size(max = 1000, message = "Tree description must be at most 1000 characters")
    private String description;

    @Size(max = 5, message = "Maximum 5 labels allowed")
    private Map<@Size(max = 15) String, @Size(max = 15) String> labels;

    private List<NodeDto> nodes;
}
