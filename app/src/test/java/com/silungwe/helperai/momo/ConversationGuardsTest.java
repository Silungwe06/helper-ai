package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ConversationGuardsTest {

    @Test
    public void screenshotChatPhrasesAreQuestionsNotNames() {
        assertTrue(ConversationGuards.isChatQuestion("How smart are"));
        assertTrue(ConversationGuards.isChatQuestion("Smart are you"));
        assertTrue(ConversationGuards.isChatQuestion("What do you"));
        assertTrue(ConversationGuards.isChatQuestion("what time is it"));
        assertTrue(ConversationGuards.isChatQuestion("open settings"));
    }

    @Test
    public void namesAndAnswersAreNotChat() {
        assertFalse(ConversationGuards.isChatQuestion("Maplelo bro"));
        assertFalse(ConversationGuards.isChatQuestion("Show me the ones with M"));
        assertFalse(ConversationGuards.isChatQuestion("the second one"));
        assertFalse(ConversationGuards.isChatQuestion("Sharon Nalungwe"));
        assertFalse(ConversationGuards.isChatQuestion("first"));
    }

    @Test
    public void letterFilter() {
        assertEquals("m", ConversationGuards.parseLetterFilter("Show me the ones with M"));
        assertEquals("b", ConversationGuards.parseLetterFilter("starting with letter b"));
        assertEquals("m", ConversationGuards.parseLetterFilter("names starting with M"));
        assertEquals("m", ConversationGuards.parseLetterFilter("M"));
        assertNull(ConversationGuards.parseLetterFilter("Maplelo bro"));
        assertNull(ConversationGuards.parseLetterFilter("Sharon"));
    }

    @Test
    public void fillerWordsAreIgnoredInNames() {
        assertEquals("Maplelo", TransactionIntentParser.parseNameAnswer("Maplelo bro"));
        assertEquals("Peter", TransactionIntentParser.parseNameAnswer("Peter please"));
        assertEquals("Maplelo", ConversationGuards.stripFiller("Maplelo bro"));
        assertEquals("Bro", ConversationGuards.stripFiller("Bro")); // never strips to nothing
        TransactionIntent t = TransactionIntentParser.parse("send 100 to maplelo bro");
        assertEquals("Maplelo", t.recipientName);
    }

    @Test
    public void wordStartMatching() {
        assertTrue(ConversationGuards.hasWordStartingWith("Maplelo Bro", "m"));
        assertTrue(ConversationGuards.hasWordStartingWith("John Mwansa", "M"));
        assertFalse(ConversationGuards.hasWordStartingWith("Sharon Banda", "m"));
    }

    @Test
    public void noneOfThem() {
        assertTrue(ConversationGuards.isNoneOfThem("none of them"));
        assertTrue(ConversationGuards.isNoneOfThem("someone else"));
        assertFalse(ConversationGuards.isNoneOfThem("the first one"));
    }
}
