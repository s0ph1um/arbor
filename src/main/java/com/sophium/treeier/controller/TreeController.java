package com.sophium.treeier.controller;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sophium.treeier.dto.ImportTreeDto;
import com.sophium.treeier.dto.NodeDto;
import com.sophium.treeier.dto.ShareTreeDto;
import com.sophium.treeier.dto.TreeDto;
import com.sophium.treeier.dto.TreeLimitsDto;
import com.sophium.treeier.dto.TreeStatisticsDto;
import com.sophium.treeier.dto.UpdateTreeDto;
import com.sophium.treeier.request.CreateTreeDto;
import com.sophium.treeier.request.CreateTreeNodeDto;
import com.sophium.treeier.request.UpdateTreeNodeDto;
import com.sophium.treeier.service.NodeService;
import com.sophium.treeier.service.TreeService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/trees")
@RequiredArgsConstructor
@Validated
public class TreeController {

    private static final Set<String> NON_LABEL_PARAMS = Set.of("page", "size", "sort", "type");

    private final TreeService treeService;
    private final NodeService nodeService;
    private final Validator validator;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<TreeDto> createTree(@Valid @RequestBody CreateTreeDto createDto) {
        TreeDto created = treeService.createTree(createDto);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/{id}")
    public ResponseEntity<TreeDto> getTree(
        @PathVariable Long id,
        @RequestParam(defaultValue = "true") boolean includeNodes) {
        TreeDto tree = includeNodes
            ? treeService.getTreeWithNodes(id)
            : treeService.getTreeWithoutNodes(id);
        return ResponseEntity.ok(tree);
    }

    @GetMapping
    public ResponseEntity<Page<TreeDto>> getTrees(
        @PageableDefault(size = 20, sort = "updatedAt", direction = Sort.Direction.DESC) Pageable pageable,
        @RequestParam(required = false) Map<String, String> labels) {

        Map<String, String> labelFilter = new HashMap<>(labels);
        labelFilter.keySet().removeAll(NON_LABEL_PARAMS);

        Page<TreeDto> trees = treeService.getTrees(pageable, labelFilter);
        return ResponseEntity.ok(trees);
    }

    @PutMapping("/{id}")
    public ResponseEntity<TreeDto> updateTree(@PathVariable Long id, @Valid @RequestBody UpdateTreeDto updateTreeDto) {
        TreeDto updated = treeService.updateTree(id, updateTreeDto);
        return ResponseEntity.ok(updated);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteTree(@PathVariable Long id) {
        treeService.deleteTree(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/fork")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<TreeDto> forkTree(
        @PathVariable Long id,
        @RequestParam(required = false) @Size(max = 255) String title) {
        TreeDto forked = treeService.forkTree(id, title);
        return ResponseEntity.status(HttpStatus.CREATED).body(forked);
    }

    @PostMapping("/{id}/share")
    public ResponseEntity<Void> shareTree(
        @PathVariable Long id,
        @Valid @RequestBody ShareTreeDto shareDto) {
        treeService.shareTree(id, shareDto.getUserIds());
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{id}/editors/{userId}")
    public ResponseEntity<Void> removeEditor(
        @PathVariable Long id,
        @PathVariable Long userId) {
        treeService.removeEditor(id, userId);
        return ResponseEntity.ok().build();
    }

    @PutMapping("/{id}/labels")
    public ResponseEntity<TreeDto> updateLabels(
        @PathVariable Long id,
        @Valid @Size(max = 5) @RequestBody Map<@Size(max = 15) String, @Size(max = 15) String> labels) {
        TreeDto updated = treeService.updateLabels(id, labels);
        return ResponseEntity.ok(updated);
    }

    @GetMapping("/limits")
    public ResponseEntity<TreeLimitsDto> getLimits() {
        return ResponseEntity.ok(treeService.getLimits());
    }

    @GetMapping("/{id}/statistics")
    public ResponseEntity<TreeStatisticsDto> getTreeStatistics(
        @PathVariable Long id) {
        TreeStatisticsDto stats = treeService.getTreeStatistics(id);
        return ResponseEntity.ok(stats);
    }

    @PostMapping("/{treeId}/node")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<NodeDto> addNode(
        @PathVariable Long treeId,
        @Valid @RequestBody CreateTreeNodeDto nodeDto) {
        NodeDto createdNode = treeService.addNodeToTree(treeId, nodeDto);
        return ResponseEntity.status(HttpStatus.CREATED).body(createdNode);
    }

    @PutMapping("/{treeId}/node/{nodeId}")
    @ResponseStatus(HttpStatus.OK)
    public ResponseEntity<NodeDto> updateNode(
        @PathVariable Long treeId,
        @PathVariable Long nodeId,
        @Valid @RequestBody UpdateTreeNodeDto updateNodeDto) {
        NodeDto updatedNode = nodeService.updateNode(treeId, nodeId, updateNodeDto);
        return ResponseEntity.status(HttpStatus.OK).body(updatedNode);
    }

    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<TreeDto> importTree(@Valid @RequestBody ImportTreeDto importDto) {
        TreeDto created = treeService.importTree(importDto);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping(value = "/import/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<TreeDto> importTreeFile(@RequestParam("file") MultipartFile file) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        mapper.findAndRegisterModules();
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        ImportTreeDto importDto = mapper.readValue(file.getInputStream(), ImportTreeDto.class);
        Set<ConstraintViolation<ImportTreeDto>> violations = validator.validate(importDto);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        TreeDto created = treeService.importTree(importDto);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<TreeDto> exportTree(@PathVariable Long id) {
        TreeDto tree = treeService.exportTree(id);
        String filename = (tree.getTitle() != null ? tree.getTitle().trim() : "tree") + ".json";
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
            .body(tree);
    }
}
