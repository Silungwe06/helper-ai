package com.silungwe.helperai.assistant;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class AssistantGuardsTest {
    @Test public void controlWordsStayLocal() {
        assertNotNull(AssistantGuards.bareControlReply("Cancel"));
        assertNotNull(AssistantGuards.bareControlReply("never mind."));
        assertNotNull(AssistantGuards.bareControlReply("1"));
        assertNotNull(AssistantGuards.bareControlReply(" 12 "));
    }

    @Test public void normalSpeechIsNotIntercepted() {
        assertNull(AssistantGuards.bareControlReply("yes"));
        assertNull(AssistantGuards.bareControlReply("cancel my subscription to netflix"));
        assertNull(AssistantGuards.bareControlReply("what is 1 plus 1"));
        assertNull(AssistantGuards.bareControlReply(null));
    }
}
