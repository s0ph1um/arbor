package com.sophium.treeier.service;

import com.sophium.treeier.config.TreeLimitsProperties;
import com.sophium.treeier.dto.NodeDto;
import com.sophium.treeier.dto.OperationType;
import com.sophium.treeier.dto.TreeUpdateNotification;
import com.sophium.treeier.entity.NodeType;
import com.sophium.treeier.entity.Tree;
import com.sophium.treeier.entity.User;
import com.sophium.treeier.exception.CyclicalTreeStructureException;
import com.sophium.treeier.exception.DepthLimitException;
import com.sophium.treeier.exception.InvalidNodeException;
import com.sophium.treeier.exception.MoveAttemptToSelfException;
import com.sophium.treeier.exception.NotFoundException;
import com.sophium.treeier.exception.NodeAlreadyExistsException;
import com.sophium.treeier.exception.RequiredFieldException;
import com.sophium.treeier.mapper.NodeMapper;
import com.sophium.treeier.repository.NodeRepository;
import com.sophium.treeier.repository.TreeJpaRepository;
import com.sophium.treeier.request.UpdateTreeNodeDto;
import com.sophium.treeier.service.messaging.TreeNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import static com.sophium.treeier.util.Constants.CANNOT_MOVE_NODE_TO_A_DESCENDANT_OF_ITSELF;
import static com.sophium.treeier.util.Constants.FIELD_TOO_LONG;
import static com.sophium.treeier.util.Constants.INVALID_LINK_VALUE;
import static com.sophium.treeier.util.Constants.MAXIMUM_DEPTH_LIMIT_REACHED;
import static com.sophium.treeier.util.Constants.MOVE_NODE_TO_ITSELF;
import static com.sophium.treeier.util.Constants.NODE_DOES_NOT_EXIST_IN_THIS_TREE;
import static com.sophium.treeier.util.Constants.NODE_ID_ALREADY_EXISTS;
import static com.sophium.treeier.util.Constants.NODE_NOT_FOUND;
import static com.sophium.treeier.util.Constants.REQUIRED_FIELD;
import static com.sophium.treeier.util.Constants.ROOT_NODE_CANNOT_BE_MODIFIED;
import static com.sophium.treeier.util.Constants.TREE_NOT_FOUND;
import static com.sophium.treeier.util.Constants.USER_CANNOT_EDIT_THIS_TREE;

@Slf4j
@Service
@RequiredArgsConstructor
public class NodeService {

    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_DESCRIPTION_LENGTH = 1000;
    private static final int MAX_LINK_LENGTH = 255;

    private final NodeRepository nodeRepository;
    private final TreeJpaRepository treeRepository;
    private final NodeMapper nodeMapper;
    private final TreeLimitsProperties limits;
    private final UserService userService;
    private final TreeNotificationService treeNotificationService;

    public NodeDto findById(Long id) {
        return nodeRepository.findById(id);
    }

    public List<NodeDto> findAllNodesFromRoot(Long rootId) {
        return nodeMapper.toDtos(nodeRepository.findAllTreeNodes(rootId));
    }

    /**
     * Validates the user-provided fields of a node: required title, length limits and the
     * type specific value (FLAG requires flagValue, LINK requires a valid http(s) URL).
     */
    public void validateNodeFields(String title, String description, NodeType nodeType, Boolean flagValue, String linkValue) {
        if (title == null || title.isBlank()) {
            throw new RequiredFieldException(String.format(REQUIRED_FIELD, "title"));
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            throw new InvalidNodeException(String.format(FIELD_TOO_LONG, "title", MAX_TITLE_LENGTH));
        }
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new InvalidNodeException(String.format(FIELD_TOO_LONG, "description", MAX_DESCRIPTION_LENGTH));
        }
        if (nodeType == NodeType.FLAG && flagValue == null) {
            throw new RequiredFieldException(String.format(REQUIRED_FIELD, "flagValue"));
        }
        if (nodeType == NodeType.LINK) {
            if (linkValue == null || linkValue.isBlank()) {
                throw new RequiredFieldException(String.format(REQUIRED_FIELD, "linkValue"));
            }
            if (linkValue.length() > MAX_LINK_LENGTH || !isValidUrl(linkValue)) {
                throw new InvalidNodeException(INVALID_LINK_VALUE);
            }
        }
    }

    private boolean isValidUrl(String value) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    @Transactional
    public NodeDto createNode(Long treeId, NodeDto node) {
        if (Objects.nonNull(node.getParentId()) && !nodeRepository.canAddChild(node.getParentId())) {
            throw new DepthLimitException(String.format(MAXIMUM_DEPTH_LIMIT_REACHED, limits.getMaxDepth()));
        }

        User currentUser = userService.getCurrentUser();
        verifyCanEdit(treeId, currentUser);

        NodeDto existingNode = nodeRepository.findById(node.getId());
        if (Objects.nonNull(existingNode)) {
            throw new NodeAlreadyExistsException(NODE_ID_ALREADY_EXISTS);
        }

        NodeDto resultNode = nodeRepository.createNode(node);
        nodeRepository.createChildrenTableEntry(resultNode);
        if (Objects.nonNull(resultNode.getParentId())) {
            nodeRepository.addNodeToParent(resultNode.getId(), resultNode.getParentId());
        }

        treeNotificationService.notify(TreeUpdateNotification.builder()
            .treeId(treeId)
            .nodeId(node.getId())
            .nodeTitle(node.getTitle())
            .operationType(OperationType.NODE_CREATED)
            .authorEmail(currentUser.getEmail())
            .authorName(currentUser.getName())
            .timestamp(Instant.now())
            .build());

        return resultNode;
    }

    @Transactional
    public NodeDto updateNode(Long treeId, Long nodeId, UpdateTreeNodeDto updateNodeDto) {
        User currentUser = userService.getCurrentUser();
        Tree tree = verifyCanEdit(treeId, currentUser);
        NodeDto node = findNodeInTree(tree, nodeId);

        NodeType nodeType = updateNodeDto.getNodeType() != null ? updateNodeDto.getNodeType() : node.getNodeType();
        if (nodeType == null) {
            nodeType = NodeType.DEFAULT;
        }
        Boolean flagValue = updateNodeDto.getFlagValue() != null ? updateNodeDto.getFlagValue() : node.getFlagValue();
        String linkValue = updateNodeDto.getLinkValue() != null ? updateNodeDto.getLinkValue() : node.getLinkValue();
        String title = updateNodeDto.getTitle() != null ? updateNodeDto.getTitle() : node.getTitle();
        String description = updateNodeDto.getDescription() != null ? updateNodeDto.getDescription() : node.getDescription();

        validateNodeFields(title, description, nodeType, flagValue, linkValue);

        node.setTitle(title);
        node.setDescription(description);
        node.setNodeType(nodeType);
        node.setFlagValue(nodeType == NodeType.FLAG ? flagValue : null);
        node.setLinkValue(nodeType == NodeType.LINK ? linkValue : null);

        NodeDto result = nodeMapper.toDto(nodeRepository.updateNode(node));

        treeNotificationService.notify(TreeUpdateNotification.builder()
            .treeId(treeId)
            .nodeId(nodeId)
            .nodeTitle(title)
            .operationType(OperationType.NODE_UPDATED)
            .authorEmail(currentUser.getEmail())
            .authorName(currentUser.getName())
            .timestamp(Instant.now())
            .build());

        return result;
    }

    @Transactional
    public void moveNode(Long treeId, Long nodeId, Long newParentId) {
        User currentUser = userService.getCurrentUser();
        Tree tree = verifyCanEdit(treeId, currentUser);

        if (Objects.equals(nodeId, newParentId)) {
            throw new MoveAttemptToSelfException(MOVE_NODE_TO_ITSELF);
        }

        NodeDto node = findNodeInTree(tree, nodeId);
        findNodeInTree(tree, newParentId);

        if (Objects.isNull(node.getParentId())) {
            throw new InvalidNodeException(ROOT_NODE_CANNOT_BE_MODIFIED);
        }

        if (nodeRepository.isDescendantOf(nodeId, newParentId)) {
            throw new CyclicalTreeStructureException(CANNOT_MOVE_NODE_TO_A_DESCENDANT_OF_ITSELF);
        }

        int newParentDepth = nodeRepository.findNodeDepth(newParentId);
        int subtreeHeight = nodeRepository.findMaxDepthInTree(nodeId);
        if (newParentDepth + 1 + subtreeHeight > limits.getMaxDepth()) {
            throw new DepthLimitException(String.format(MAXIMUM_DEPTH_LIMIT_REACHED, limits.getMaxDepth()));
        }

        Long oldParentId = node.getParentId();
        node.setParentId(newParentId);

        nodeRepository.removeNodeFromParent(nodeId, oldParentId);
        nodeRepository.updateNode(node);
        nodeRepository.addNodeToParent(nodeId, newParentId);
        nodeRepository.updateClosureParent(nodeId, newParentId);

        refreshTreeStatistics(tree);

        treeNotificationService.notify(TreeUpdateNotification.builder()
            .treeId(treeId)
            .nodeId(nodeId)
            .nodeTitle(node.getTitle())
            .operationType(OperationType.NODE_MOVED)
            .oldParentId(oldParentId)
            .newParentId(newParentId)
            .authorEmail(currentUser.getEmail())
            .authorName(currentUser.getName())
            .timestamp(Instant.now())
            .build());
    }

    @Transactional
    public List<Long> deleteNodeAndDescendants(Long treeId, Long nodeId) {
        User currentUser = userService.getCurrentUser();
        Tree tree = verifyCanEdit(treeId, currentUser);
        NodeDto node = findNodeInTree(tree, nodeId);

        if (Objects.isNull(node.getParentId())) {
            throw new InvalidNodeException(ROOT_NODE_CANNOT_BE_MODIFIED);
        }

        log.info("Deleting node {} and its descendants", nodeId);
        List<Long> deletedNodes = nodeRepository.deleteNodeAndDescendants(nodeId);
        log.info("Deleted nodes: {}", deletedNodes);

        refreshTreeStatistics(tree);

        treeNotificationService.notify(TreeUpdateNotification.builder()
            .treeId(treeId)
            .nodeId(nodeId)
            .nodeTitle(node.getTitle())
            .operationType(OperationType.NODE_DELETED)
            .authorEmail(currentUser.getEmail())
            .authorName(currentUser.getName())
            .deletedNodeIds(deletedNodes)
            .timestamp(Instant.now())
            .build());

        return deletedNodes;
    }

    /**
     * Recomputes the cached node count and max depth of the tree from the closure table.
     */
    public void refreshTreeStatistics(Tree tree) {
        Integer nodeCount = nodeRepository.countDescendants(tree.getRootNodeId()).intValue() + 1;
        Integer maxDepth = nodeRepository.findMaxDepthInTree(tree.getRootNodeId());
        tree.setNodeCount(nodeCount);
        tree.setMaxDepth(maxDepth != null ? maxDepth : 0);
        treeRepository.save(tree);
    }

    private NodeDto findNodeInTree(Tree tree, Long nodeId) {
        NodeDto node = nodeRepository.findById(nodeId);
        if (Objects.isNull(node)) {
            throw new NotFoundException(String.format(NODE_NOT_FOUND, nodeId));
        }
        if (!Objects.equals(tree.getRootNodeId(), node.getRootId())) {
            throw new NotFoundException(String.format(NODE_DOES_NOT_EXIST_IN_THIS_TREE, nodeId));
        }
        return node;
    }

    private Tree verifyCanEdit(Long treeId, User currentUser) {
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        if (!tree.canEdit(currentUser)) {
            throw new AccessDeniedException(USER_CANNOT_EDIT_THIS_TREE);
        }
        return tree;
    }
}
