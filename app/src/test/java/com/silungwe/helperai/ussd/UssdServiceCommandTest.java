package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.ussd.core.UssdServiceCommand;

import org.junit.Test;

public class UssdServiceCommandTest {

    @Test
    public void typedCode() {
        UssdServiceCommand c = UssdServiceCommand.parse("Add USSD service Ikali Data and Voice code *117#");
        assertNotNull(c);
        assertEquals("*117#", c.code);
        assertEquals("Ikali Data and Voice", c.name);
    }

    @Test
    public void spokenCode() {
        UssdServiceCommand c = UssdServiceCommand.parse("add ikali data and voice with code star one one seven hash");
        assertNotNull(c);
        assertEquals("*117#", c.code);
        assertEquals("Ikali Data and Voice", c.name);
    }

    @Test
    public void wellKnownIkali() {
        UssdServiceCommand c = UssdServiceCommand.parse("add Ikali data and voice");
        assertNotNull(c);
        assertEquals("*117#", c.code);
        assertTrue(c.codeFromBuiltIn);
    }

    @Test
    public void notACommand() {
        assertNull(UssdServiceCommand.parse("show me the data packages"));
        assertNull(UssdServiceCommand.parse("add a contact called Paul"));
        assertNull(UssdServiceCommand.parse("add ussd service mystery"));
    }
}
