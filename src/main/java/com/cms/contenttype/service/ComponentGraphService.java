package com.cms.contenttype.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.contenttype.repository.SchemaUsageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Guards the component reference graph: no cycles (direct, indirect or self), and no
 * chain deeper than {@value #MAX_NESTING_DEPTH} components.
 */
@Service
public class ComponentGraphService {

    /** Maximum component nesting. A component field on a content type is level 1. */
    public static final int MAX_NESTING_DEPTH = 5;

    private final SchemaUsageRepository usage;

    public ComponentGraphService(SchemaUsageRepository usage) {
        this.usage = usage;
    }

    /**
     * Validate a component write before persisting it: the stored graph with this
     * component's outgoing references replaced must stay acyclic and shallow enough.
     */
    @Transactional(readOnly = true)
    public void requireValidGraph(String uid, Set<String> outgoing) {
        Map<String, Set<String>> graph = new HashMap<>(usage.componentEdges());
        graph.put(uid, new LinkedHashSet<>(outgoing));

        detectCycle(uid, graph, new HashSet<>(), new HashSet<>());
        int depth = depth(uid, graph, new HashMap<>());
        if (depth > MAX_NESTING_DEPTH) {
            throw new ApiException(ErrorCode.COMPONENT_DEPTH_EXCEEDED,
                    "Component nesting exceeds the maximum depth of " + MAX_NESTING_DEPTH + ".");
        }
    }

    /** Depth check for a component referenced by a content type. */
    @Transactional(readOnly = true)
    public void requireDepthWithinLimit(String componentUid) {
        Map<String, Set<String>> graph = usage.componentEdges();
        int depth = depth(componentUid, graph, new HashMap<>());
        if (depth > MAX_NESTING_DEPTH) {
            throw new ApiException(ErrorCode.COMPONENT_DEPTH_EXCEEDED,
                    "Component nesting exceeds the maximum depth of " + MAX_NESTING_DEPTH + ".");
        }
    }

    private void detectCycle(String node,
                             Map<String, Set<String>> graph,
                             Set<String> visiting,
                             Set<String> visited) {
        if (visited.contains(node)) {
            return;
        }
        if (!visiting.add(node)) {
            throw new ApiException(ErrorCode.COMPONENT_CYCLE,
                    "Component reference would create a cycle.");
        }
        for (String next : graph.getOrDefault(node, Set.of())) {
            detectCycle(next, graph, visiting, visited);
        }
        visiting.remove(node);
        visited.add(node);
    }

    private int depth(String node, Map<String, Set<String>> graph, Map<String, Integer> memo) {
        Integer cached = memo.get(node);
        if (cached != null) {
            return cached;
        }
        int deepest = 1;
        for (String next : graph.getOrDefault(node, Set.of())) {
            deepest = Math.max(deepest, 1 + depth(next, graph, memo));
        }
        memo.put(node, deepest);
        return deepest;
    }
}
