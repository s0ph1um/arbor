package com.sophium.treeier.repository;

import com.sophium.treeier.config.TreeLimitsProperties;
import com.sophium.treeier.dto.NodeDto;
import com.sophium.treeier.entity.ClosureEntity;
import com.sophium.treeier.entity.NodeEntity;
import com.sophium.treeier.exception.NotFoundException;
import com.sophium.treeier.mapper.NodeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;

import static com.sophium.treeier.util.Constants.NODE_NOT_FOUND;

@Repository
@RequiredArgsConstructor
public class NodeRepository {

    private final NodeJpaRepository nodeJpaRepository;
    private final ClosureRepository closureJpaRepository;
    private final NodeMapper nodeMapper;
    private final TreeLimitsProperties limits;

    public NodeDto findById(long id) {
        NodeEntity node = nodeJpaRepository.findById(id).orElse(null);
        if (Objects.isNull(node)) {
            return null;
        }
        return nodeMapper.toDto(node);
    }

    public NodeEntity findNodeEntityById(Long id) {
        return nodeJpaRepository.findById(id).orElse(null);
    }

    public NodeDto createNode(NodeDto node) {
        NodeEntity entity = nodeMapper.toEntity(node);
        NodeEntity saved = nodeJpaRepository.save(entity);
        return findById(saved.getId());
    }

    public NodeEntity updateNode(NodeDto node) {
        NodeEntity entity = nodeJpaRepository.findById(node.getId()).orElse(null);
        if (Objects.nonNull(entity)) {
            entity.setParentId(node.getParentId());
            entity.setRootId(node.getRootId());
            entity.setTitle(node.getTitle());
            entity.setDescription(node.getDescription());
            entity.setNodeType(node.getNodeType());
            entity.setFlagValue(node.getFlagValue());
            entity.setLinkValue(node.getLinkValue());
            return nodeJpaRepository.save(entity);
        }
        throw new NotFoundException(NODE_NOT_FOUND);
    }

    public void createChildrenTableEntry(NodeDto node) {
        ClosureEntity selfReference = new ClosureEntity();
        selfReference.setAncestor(node.getId());
        selfReference.setDescendant(node.getId());
        selfReference.setDepth(0);
        selfReference.setParent(node.getParentId());
        selfReference.setRoot(node.getRootId());

        closureJpaRepository.save(selfReference);
    }

    public void addNodeToParent(Long nodeId, Long parentId) {
        if (Objects.nonNull(parentId)) {
            closureJpaRepository.addNodeToParent(nodeId, parentId);
        }
    }

    public void removeNodeFromParent(Long nodeId, Long parentId) {
        if (Objects.nonNull(parentId)) {
            closureJpaRepository.removeNodeFromParent(nodeId, parentId);
        }
    }

    public void updateClosureParent(Long nodeId, Long parentId) {
        closureJpaRepository.updateParent(nodeId, parentId);
    }

    public boolean isDescendantOf(Long parentId, Long childId) {
        return closureJpaRepository.existsByAncestorAndDescendant(parentId, childId);
    }

    public List<NodeEntity> findDirectChildren(Long nodeId) {
        return closureJpaRepository.findDirectChildren(nodeId);
    }

    public Long countDescendants(Long nodeId) {
        return closureJpaRepository.countDescendants(nodeId);
    }

    public boolean canAddChild(Long parentId) {
        Integer currentDepth = findNodeDepth(parentId);
        return currentDepth == null || currentDepth < limits.getMaxDepth();
    }

    public Integer findNodeDepth(Long nodeId) {
        return closureJpaRepository.findMaxDepth(nodeId);
    }

    public Integer findMaxDepthInTree(Long rootId) {
        return closureJpaRepository.findMaxDepthInTree(rootId);
    }

    public Map<Integer, Integer> countNodesPerLevel(Long rootId) {
        List<Object[]> results = closureJpaRepository.countNodesPerLevel(rootId);
        Map<Integer, Integer> nodesPerLevel = new HashMap<>();

        for (Object[] result : results) {
            Integer level = ((Number) result[0]).intValue();
            Integer count = ((Number) result[1]).intValue();
            nodesPerLevel.put(level, count);
        }

        return nodesPerLevel;
    }

    public List<NodeEntity> findAllTreeNodes(Long rootId) {
        return closureJpaRepository.findAllTreeNodes(rootId);
    }

    @Transactional
    public List<Long> deleteNodeAndDescendants(Long nodeId) {
        Optional<NodeEntity> nodeToDelete = nodeJpaRepository.findById(nodeId);

        if (nodeToDelete.isEmpty()) {
            throw new NotFoundException(String.format(NODE_NOT_FOUND, nodeId));
        }
        List<Long> nodesToDelete = closureJpaRepository.findDescendantIds(nodeId);
        nodesToDelete.add(nodeId);

        closureJpaRepository.deleteByDescendantIn(nodesToDelete);

        nodeJpaRepository.deleteAllById(nodesToDelete);
        return nodesToDelete;
    }

}
