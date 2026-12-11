package com.sophium.treeier.service;

import com.sophium.treeier.config.TreeLimitsProperties;
import com.sophium.treeier.dto.ImportTreeDto;
import com.sophium.treeier.dto.TreeLimitsDto;
import com.sophium.treeier.dto.NodeDto;
import com.sophium.treeier.dto.TreeDto;
import com.sophium.treeier.dto.TreeStatisticsDto;
import com.sophium.treeier.dto.UpdateTreeDto;
import com.sophium.treeier.entity.NodeEntity;
import com.sophium.treeier.entity.NodeType;
import com.sophium.treeier.entity.Tree;
import com.sophium.treeier.entity.User;
import com.sophium.treeier.exception.DepthLimitException;
import com.sophium.treeier.exception.NotFoundException;
import com.sophium.treeier.exception.NodeLimitException;
import com.sophium.treeier.mapper.TreeMapper;
import com.sophium.treeier.mapper.TreeNodeMapper;
import com.sophium.treeier.repository.NodeRepository;
import com.sophium.treeier.repository.TreeJpaRepository;
import com.sophium.treeier.repository.UserRepository;
import com.sophium.treeier.request.CreateTreeDto;
import com.sophium.treeier.request.CreateTreeNodeDto;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static com.sophium.treeier.util.Constants.MAXIMUM_DEPTH_LIMIT_REACHED;
import static com.sophium.treeier.util.Constants.MAXIMUM_NODES_LIMIT_REACHED;
import static com.sophium.treeier.util.Constants.NODE_DOES_NOT_EXIST_IN_THIS_TREE;
import static com.sophium.treeier.util.Constants.NODE_NOT_FOUND;
import static com.sophium.treeier.util.Constants.TREE_NOT_FOUND;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class TreeService {

    private static final int MAX_TITLE_LENGTH = 255;

    private final AtomicLong nodeIdCounter = new AtomicLong(System.currentTimeMillis());

    private final TreeJpaRepository treeRepository;
    private final NodeService nodeService;
    private final NodeRepository nodeRepository;
    private final UserRepository userRepository;
    private final UserService userService;
    private final TreeMapper treeMapper;
    private final TreeNodeMapper treeNodeMapper;
    private final TreeLimitsProperties limits;

    public TreeDto createTree(CreateTreeDto dto) {

        NodeDto rootNode = new NodeDto();
        rootNode.setId(generateNodeId());
        rootNode.setRootId(rootNode.getId());
        rootNode.setTitle(dto.getTitle());
        rootNode.setDescription(dto.getDescription());

        rootNode.setNodeType(NodeType.DEFAULT);
        rootNode.setDepth(0);

        NodeDto createdRootNode = nodeRepository.createNode(rootNode);
        nodeRepository.createChildrenTableEntry(createdRootNode);

        Tree tree = Tree.builder()
            .title(dto.getTitle())
            .description(dto.getDescription())
            .labels(dto.getLabels() != null ? dto.getLabels() : new HashMap<>())
            .rootNodeId(createdRootNode.getId())
            .nodeCount(1)
            .maxDepth(0)
            .build();

        tree.setOwner(userService.getCurrentUser());

        Tree savedTree = treeRepository.save(tree);

        return toDto(savedTree);
    }

    public TreeDto forkTree(Long treeId, String newTitle) {
        Tree originalTree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        Map<Long, Long> idMapping = copyNodeStructure(originalTree.getRootNodeId());

        Tree forkedTree = Tree.builder()
            .title(resolveForkTitle(originalTree, newTitle))
            .description(originalTree.getDescription())
            .labels(new HashMap<>(originalTree.getLabels()))
            .parentTree(originalTree)
            .rootNodeId(idMapping.get(originalTree.getRootNodeId()))
            .nodeCount(originalTree.getNodeCount())
            .maxDepth(originalTree.getMaxDepth())
            .build();

        forkedTree.setOwner(userService.getCurrentUser());

        return toDto(treeRepository.save(forkedTree));
    }

    private String resolveForkTitle(Tree originalTree, String newTitle) {
        if (newTitle != null && !newTitle.isBlank()) {
            return newTitle;
        }
        String title = originalTree.getTitle() + " (Fork)";
        return title.length() > MAX_TITLE_LENGTH ? title.substring(0, MAX_TITLE_LENGTH) : title;
    }

    private TreeDto toDto(Tree tree) {
        return withParentState(treeMapper.toDto(tree), tree);
    }

    private TreeDto toDtoWithoutNodes(Tree tree) {
        return withParentState(treeMapper.toDtoWithoutNodes(tree), tree);
    }

    private TreeDto withParentState(TreeDto dto, Tree tree) {
        if (tree.getParentTree() != null) {
            dto.setParentTreeDeleted(!treeRepository.existsById(tree.getParentTree().getId()));
        }
        return dto;
    }

    public TreeDto updateTree(Long treeId, UpdateTreeDto dto) {
        User currentUser = userService.getCurrentUser();
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        if (!tree.isOwner(currentUser)) {
            throw new AccessDeniedException("Only owner can edit tree metadata");
        }

        if (dto.getTitle() != null) {
            tree.setTitle(dto.getTitle());
        }
        if (dto.getDescription() != null) {
            tree.setDescription(dto.getDescription());
        }
        if (dto.getLabels() != null) {
            tree.setLabels(dto.getLabels());
        }

        Tree saved = treeRepository.save(tree);
        return toDto(saved);
    }

    public void deleteTree(Long treeId) {
        User currentUser = userService.getCurrentUser();
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        if (!tree.isOwner(currentUser)) {
            throw new AccessDeniedException("Only owner can delete tree");
        }

        tree.softDelete(currentUser.getName());
        treeRepository.save(tree);
    }

    @Transactional(readOnly = true)
    public Page<TreeDto> getTrees(Pageable pageable, Map<String, String> labels) {
        Page<Tree> trees;

        if (labels != null && !labels.isEmpty()) {
            trees = treeRepository.findByLabels(labels, pageable);
        } else {
            trees = treeRepository.findAll(pageable);
        }

        return trees.map(this::toDtoWithoutNodes);
    }

    public void shareTree(Long treeId, List<Long> userIds) {
        User currentUser = userService.getCurrentUser();
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        if (!tree.isOwner(currentUser)) {
            throw new AccessDeniedException("Only owner can share tree");
        }

        Set<User> editors = new HashSet<>(userRepository.findAllById(userIds));
        tree.getEditors().addAll(editors);

        treeRepository.save(tree);
    }

    public void removeEditor(Long treeId, Long userId) {
        User currentUser = userService.getCurrentUser();
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        if (!tree.isOwner(currentUser)) {
            throw new AccessDeniedException("Only owner can manage editors");
        }

        tree.getEditors().removeIf(editor -> editor.getId().equals(userId));
        treeRepository.save(tree);
    }

    @Transactional(readOnly = true)
    public TreeDto exportTree(Long treeId) {
        TreeDto tree = getTreeWithNodes(treeId);
        clearComments(tree.getNodes());
        return tree;
    }

    private void clearComments(List<NodeDto> nodes) {
        if (nodes == null) {
            return;
        }
        for (NodeDto node : nodes) {
            node.setComments(null);
            clearComments(node.getChildren());
        }
    }

    @Transactional(readOnly = true)
    public TreeDto getTreeWithNodes(Long treeId) {
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        List<NodeDto> nodes = loadTreeStructure(tree.getRootNodeId());

        TreeDto dto = toDto(tree);
        dto.setNodes(nodes);
        return dto;
    }

    @Transactional(readOnly = true)
    public TreeDto getTreeWithoutNodes(Long treeId) {
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));
        return toDtoWithoutNodes(tree);
    }

    private List<NodeDto> loadTreeStructure(Long rootNodeId) {
        NodeDto rootNode = nodeService.findById(rootNodeId);
        loadChildrenRecursively(rootNode);
        return List.of(rootNode);
    }

    private void loadChildrenRecursively(NodeDto parent) {
        List<NodeEntity> directChildren = nodeRepository.findDirectChildren(parent.getId());

        List<NodeDto> children = directChildren.stream()
            .map(child -> {
                NodeDto childDto = treeNodeMapper.toDto(child);
                loadChildrenRecursively(childDto);
                return childDto;
            })
            .toList();

        parent.setChildren(children);
    }

    public TreeDto updateLabels(Long treeId, Map<String, String> labels) {
        User currentUser = userService.getCurrentUser();
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        if (!tree.isOwner(currentUser)) {
            throw new AccessDeniedException("Only owner can edit tree metadata");
        }

        tree.getLabels().clear();
        tree.getLabels().putAll(labels);
        Tree saved = treeRepository.save(tree);
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public TreeLimitsDto getLimits() {
        return new TreeLimitsDto(limits.getMaxNodes(), limits.getMaxDepth());
    }

    @Transactional(readOnly = true)
    public TreeStatisticsDto getTreeStatistics(Long treeId) {
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        Map<Integer, Integer> nodesPerLevel = nodeRepository.countNodesPerLevel(tree.getRootNodeId());

        return new TreeStatisticsDto(
            treeId,
            tree.getNodeCount(),
            tree.getMaxDepth(),
            tree.getForks().size(),
            tree.getUpdatedAt(),
            nodesPerLevel
        );
    }

    public NodeDto addNodeToTree(Long treeId, CreateTreeNodeDto createNodeDto) {
        User currentUser = userService.getCurrentUser();
        Tree tree = treeRepository.findById(treeId)
            .orElseThrow(() -> new NotFoundException(String.format(TREE_NOT_FOUND, treeId)));

        if (!tree.canEdit(currentUser)) {
            throw new AccessDeniedException("User cannot edit this tree");
        }

        NodeType nodeType = createNodeDto.getNodeType() != null ? createNodeDto.getNodeType() : NodeType.DEFAULT;
        nodeService.validateNodeFields(createNodeDto.getTitle(), createNodeDto.getDescription(), nodeType,
            createNodeDto.getFlagValue(), createNodeDto.getLinkValue());

        if (tree.getNodeCount() >= limits.getMaxNodes()) {
            throw new NodeLimitException(String.format(MAXIMUM_NODES_LIMIT_REACHED, limits.getMaxNodes()));
        }

        if (nonNull(createNodeDto.getParentId())) {
            NodeDto parentNode = nodeService.findById(createNodeDto.getParentId());
            if (isNull(parentNode)) {
                throw new NotFoundException(String.format(NODE_NOT_FOUND, createNodeDto.getParentId()));
            } else if (!Objects.equals(parentNode.getRootId(), tree.getRootNodeId())) {
                throw new NotFoundException(String.format(NODE_DOES_NOT_EXIST_IN_THIS_TREE, createNodeDto.getParentId()));
            } else if (parentNode.getDepth() >= limits.getMaxDepth()) {
                throw new DepthLimitException(String.format(MAXIMUM_DEPTH_LIMIT_REACHED, limits.getMaxDepth()));
            }
        }

        NodeDto newNode = populateNewTreeNode(tree, createNodeDto, nodeType);
        NodeDto created = nodeService.createNode(treeId, newNode);

        nodeService.refreshTreeStatistics(tree);

        return treeNodeMapper.nodeDtoToTreeNodeDto(created);
    }

    private @NonNull NodeDto populateNewTreeNode(Tree tree, CreateTreeNodeDto createNodeDto, NodeType nodeType) {
        NodeDto newNode = new NodeDto();
        newNode.setId(generateNodeId());
        newNode.setParentId(createNodeDto.getParentId() != null ? createNodeDto.getParentId() : tree.getRootNodeId());
        newNode.setRootId(tree.getRootNodeId());
        newNode.setTitle(createNodeDto.getTitle());
        newNode.setDescription(createNodeDto.getDescription());
        newNode.setNodeType(nodeType);
        newNode.setFlagValue(nodeType == NodeType.FLAG ? createNodeDto.getFlagValue() : null);
        newNode.setLinkValue(nodeType == NodeType.LINK ? createNodeDto.getLinkValue() : null);
        return newNode;
    }

    private Map<Long, Long> copyNodeStructure(Long rootNodeId) {
        Map<Long, Long> oldToNewIdMapping = new HashMap<>();

        NodeDto rootNode = nodeService.findById(rootNodeId);
        List<NodeDto> allDescendants = nodeService.findAllNodesFromRoot(rootNodeId);

        NodeDto newRoot = new NodeDto();
        newRoot.setId(generateNodeId());
        newRoot.setRootId(newRoot.getId());
        newRoot.setTitle(rootNode.getTitle());
        newRoot.setDescription(rootNode.getDescription());
        newRoot.setNodeType(rootNode.getNodeType() != null ? rootNode.getNodeType() : NodeType.DEFAULT);
        newRoot.setFlagValue(rootNode.getFlagValue());
        newRoot.setLinkValue(rootNode.getLinkValue());
        newRoot.setDepth(0);

        NodeDto createdRoot = nodeRepository.createNode(newRoot);
        nodeRepository.createChildrenTableEntry(createdRoot);
        oldToNewIdMapping.put(rootNodeId, createdRoot.getId());

        allDescendants.sort(Comparator.comparing(NodeDto::getDepth));

        for (NodeDto descendant : allDescendants) {
            NodeDto newNode = new NodeDto();
            newNode.setId(generateNodeId());

            Long newParentId = oldToNewIdMapping.get(descendant.getParentId());
            newNode.setParentId(newParentId);
            newNode.setRootId(createdRoot.getId());

            copyNodeDetails(descendant.getId(), newNode);

            NodeDto createdNode = nodeRepository.createNode(newNode);
            nodeRepository.createChildrenTableEntry(createdNode);
            nodeRepository.addNodeToParent(createdNode.getId(), newParentId);

            oldToNewIdMapping.put(descendant.getId(), createdNode.getId());
        }

        return oldToNewIdMapping;
    }

    private void copyNodeDetails(Long sourceNodeId, NodeDto targetNode) {
        NodeEntity sourceEntity = nodeRepository.findNodeEntityById(sourceNodeId);
        if (sourceEntity != null) {
            targetNode.setTitle(sourceEntity.getTitle());
            targetNode.setDescription(sourceEntity.getDescription());
            targetNode.setNodeType(sourceEntity.getNodeType());
            targetNode.setFlagValue(sourceEntity.getFlagValue());
            targetNode.setLinkValue(sourceEntity.getLinkValue());
        }
    }

    public TreeDto importTree(ImportTreeDto dto) {
        User currentUser = userService.getCurrentUser();

        Tree tree = Tree.builder()
            .title(dto.getTitle())
            .description(dto.getDescription())
            .labels(dto.getLabels() != null ? new HashMap<>(dto.getLabels()) : new HashMap<>())
            .owner(currentUser)
            .nodeCount(1)
            .maxDepth(0)
            .build();

        List<NodeDto> nodes = dto.getNodes();
        if (nodes == null || nodes.isEmpty()) {
            NodeDto rootNode = new NodeDto();
            rootNode.setId(generateNodeId());
            rootNode.setRootId(rootNode.getId());
            rootNode.setTitle(dto.getTitle());
            rootNode.setDescription(dto.getDescription());
            rootNode.setNodeType(NodeType.DEFAULT);
            rootNode.setDepth(0);

            NodeDto createdRoot = nodeRepository.createNode(rootNode);
            nodeRepository.createChildrenTableEntry(createdRoot);

            tree.setRootNodeId(createdRoot.getId());
            tree.setNodeCount(1);
            tree.setMaxDepth(0);
        } else {
            NodeDto rootSource = nodes.stream()
                .filter(n -> n.getParentId() == null)
                .findFirst()
                .orElse(nodes.get(0));

            Long rootId = generateNodeId();

            NodeDto rootNode = new NodeDto();
            rootNode.setId(rootId);
            rootNode.setRootId(rootId);
            rootNode.setParentId(null);
            rootNode.setTitle(rootSource.getTitle() != null ? rootSource.getTitle() : dto.getTitle());
            rootNode.setDescription(rootSource.getDescription() != null ? rootSource.getDescription() : dto.getDescription());
            rootNode.setNodeType(rootSource.getNodeType() != null ? rootSource.getNodeType() : NodeType.DEFAULT);
            rootNode.setFlagValue(rootSource.getFlagValue());
            rootNode.setLinkValue(rootSource.getLinkValue());
            rootNode.setDepth(0);
            validateImportedNode(rootNode);

            NodeDto createdRoot = nodeRepository.createNode(rootNode);
            nodeRepository.createChildrenTableEntry(createdRoot);

            tree.setRootNodeId(rootId);

            List<NodeDto> rootChildren = rootSource.getChildren();
            if ((rootChildren == null || rootChildren.isEmpty()) && nodes.size() > 1) {
                rootChildren = nestFlatNodes(nodes, rootSource);
            }

            int totalNodes = 1;
            int maxDepth = 0;

            if (rootChildren != null && !rootChildren.isEmpty()) {
                ImportStats stats = importChildrenRecursively(rootChildren, rootId, rootId, 1);
                totalNodes += stats.count();
                maxDepth = stats.maxDepth();
            }

            if (totalNodes > limits.getMaxNodes()) {
                throw new NodeLimitException(String.format(MAXIMUM_NODES_LIMIT_REACHED, limits.getMaxNodes()));
            }

            tree.setNodeCount(totalNodes);
            tree.setMaxDepth(maxDepth);
        }

        Tree savedTree = treeRepository.save(tree);
        return getTreeWithNodes(savedTree.getId());
    }

    /**
     * Converts a flat node list (linked through parentId) into the direct children of the root node.
     * Nodes whose parent is unknown are attached to the root; nodes that are not reachable from the root
     * (e.g. cyclic references) are ignored.
     */
    private List<NodeDto> nestFlatNodes(List<NodeDto> nodes, NodeDto rootSource) {
        Map<Long, NodeDto> byId = new HashMap<>();
        for (NodeDto node : nodes) {
            if (node.getId() != null) {
                byId.putIfAbsent(node.getId(), node);
            }
        }

        Map<NodeDto, List<NodeDto>> childrenByParent = new IdentityHashMap<>();
        for (NodeDto node : nodes) {
            if (node == rootSource) {
                continue;
            }
            NodeDto parent = node.getParentId() != null ? byId.get(node.getParentId()) : null;
            if (parent == null || parent == node) {
                parent = rootSource;
            }
            childrenByParent.computeIfAbsent(parent, k -> new ArrayList<>()).add(node);
        }

        List<NodeDto> rootChildren = new ArrayList<>();
        Set<NodeDto> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        visited.add(rootSource);
        collectReachable(rootSource, childrenByParent, visited, rootChildren);
        return rootChildren;
    }

    private void collectReachable(NodeDto parent, Map<NodeDto, List<NodeDto>> childrenByParent,
                                  Set<NodeDto> visited, List<NodeDto> directChildren) {
        for (NodeDto child : childrenByParent.getOrDefault(parent, List.of())) {
            if (!visited.add(child)) {
                continue;
            }
            NodeDto copy = new NodeDto();
            copy.setTitle(child.getTitle());
            copy.setDescription(child.getDescription());
            copy.setNodeType(child.getNodeType());
            copy.setFlagValue(child.getFlagValue());
            copy.setLinkValue(child.getLinkValue());
            List<NodeDto> grandChildren = new ArrayList<>();
            collectReachable(child, childrenByParent, visited, grandChildren);
            copy.setChildren(grandChildren);
            directChildren.add(copy);
        }
    }

    private void validateImportedNode(NodeDto node) {
        nodeService.validateNodeFields(node.getTitle(), node.getDescription(),
            node.getNodeType() != null ? node.getNodeType() : NodeType.DEFAULT,
            node.getFlagValue(), node.getLinkValue());
    }

    private record ImportStats(int count, int maxDepth) {}

    private ImportStats importChildrenRecursively(List<NodeDto> children, Long parentId, Long rootId, int currentDepth) {
        if (currentDepth > limits.getMaxDepth()) {
            throw new DepthLimitException(String.format(MAXIMUM_DEPTH_LIMIT_REACHED, limits.getMaxDepth()));
        }

        int count = 0;
        int maxDepth = currentDepth;

        for (NodeDto childSource : children) {
            validateImportedNode(childSource);

            Long childId = generateNodeId();
            NodeDto childNode = new NodeDto();
            childNode.setId(childId);
            childNode.setRootId(rootId);
            childNode.setParentId(parentId);
            childNode.setTitle(childSource.getTitle());
            childNode.setDescription(childSource.getDescription());
            childNode.setNodeType(childSource.getNodeType() != null ? childSource.getNodeType() : NodeType.DEFAULT);
            childNode.setFlagValue(childNode.getNodeType() == NodeType.FLAG ? childSource.getFlagValue() : null);
            childNode.setLinkValue(childNode.getNodeType() == NodeType.LINK ? childSource.getLinkValue() : null);

            NodeDto created = nodeRepository.createNode(childNode);
            nodeRepository.createChildrenTableEntry(created);
            nodeRepository.addNodeToParent(created.getId(), parentId);
            count++;

            if (childSource.getChildren() != null && !childSource.getChildren().isEmpty()) {
                ImportStats childStats = importChildrenRecursively(childSource.getChildren(), childId, rootId, currentDepth + 1);
                count += childStats.count();
                if (childStats.maxDepth() > maxDepth) {
                    maxDepth = childStats.maxDepth();
                }
            }
        }

        return new ImportStats(count, maxDepth);
    }

    private Long generateNodeId() {
        return nodeIdCounter.incrementAndGet();
    }
}
