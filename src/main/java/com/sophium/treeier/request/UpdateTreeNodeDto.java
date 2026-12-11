package com.sophium.treeier.request;

import com.sophium.treeier.entity.NodeType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UpdateTreeNodeDto {
    private String title;
    private String description;
    private NodeType nodeType;
    private Boolean flagValue;
    private String linkValue;
}
