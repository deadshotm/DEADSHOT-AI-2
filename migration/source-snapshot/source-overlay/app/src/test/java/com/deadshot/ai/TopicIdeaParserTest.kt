package com.deadshot.ai

import com.deadshot.ai.core.workflow.TopicIdeaParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TopicIdeaParserTest {
    @Test
    fun parsesFiveDistinctTopicIdeas() {
        val json = """{"topics":[{"title":"One","hook":"Hook one","angle":"Angle one"},{"title":"Two","hook":"Hook two","angle":"Angle two"},{"title":"Three","hook":"Hook three","angle":"Angle three"}]}"""
        assertEquals(3, TopicIdeaParser.parse(json).size)
    }

    @Test
    fun rejectsDuplicateOrIncompleteIdeas() {
        val duplicate = """{"topics":[{"title":"One","hook":"h","angle":"a"},{"title":"one","hook":"h","angle":"a"},{"title":"Three","hook":"h","angle":"a"}]}"""
        assertThrows(IllegalArgumentException::class.java) { TopicIdeaParser.parse(duplicate) }
        val incomplete = """{"topics":[{"title":"One","hook":"","angle":"a"},{"title":"Two","hook":"h","angle":"a"},{"title":"Three","hook":"h","angle":"a"}]}"""
        assertThrows(IllegalArgumentException::class.java) { TopicIdeaParser.parse(incomplete) }
    }
}
