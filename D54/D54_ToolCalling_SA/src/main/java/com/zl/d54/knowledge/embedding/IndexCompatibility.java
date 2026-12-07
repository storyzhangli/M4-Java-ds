package com.zl.d54.knowledge.embedding;

import com.zl.d54.knowledge.embedding.EmbeddingModelDescriptor;

/**
 * Compatibility decision for writing a candidate model's vectors into an index.
 */
public record IndexCompatibility(
        boolean compatible,
        String reason,
        VectorIndexMetadata index,
        EmbeddingModelDescriptor candidate) {
}
