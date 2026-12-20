package com.deadshot.ai

import com.deadshot.ai.core.knowledge.KnowledgeModule
import com.deadshot.ai.core.knowledge.rankKnowledgeModules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeEngineSearchTest {
    private val modules = listOf(
        KnowledgeModule("gi_reasoning_basics", "general_intelligence", "Reasoning Fundamentals",
            listOf("logic", "problem decomposition", "evidence evaluation"), "planned"),
        KnowledgeModule("cs_foundations", "computer_science", "Computer Science Foundations",
            listOf("data structures", "algorithms"), "planned")
    )

    @Test fun keywordOverlapFindsRelevantLocalCatalogueEntries() {
        val found = rankKnowledgeModules(modules, "logic and problem decomposition", 3)
        assertEquals("gi_reasoning_basics", found.first().id)
    }

    @Test fun blankQueryReturnsNoCatalogueEntries() {
        assertTrue(rankKnowledgeModules(modules, "   ", 3).isEmpty())
    }
}
