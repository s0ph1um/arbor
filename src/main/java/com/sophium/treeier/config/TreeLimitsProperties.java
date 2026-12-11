package com.sophium.treeier.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Tree size limits. {@code maxDepth} is the number of levels below the root node
 * (the root itself is at depth 0 and is not counted).
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "treeier.limits")
public class TreeLimitsProperties {

    private int maxNodes = 10000;

    private int maxDepth = 5;
}
