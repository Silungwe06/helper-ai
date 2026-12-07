package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.voice.RecognitionAlternatives;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class HeardNamesTest {

    private static List<ContactResolver.Candidate> contacts() {
        List<ContactResolver.Candidate> r = new ArrayList<ContactResolver.Candidate>();
        r.add(new ContactResolver.Candidate("Ba Paul", "0762365914"));
        r.add(new ContactResolver.Candidate("Paul Chanda Mapalo", "0971732745"));
        r.add(new ContactResolver.Candidate("Paul Kalu", "0766594599"));
        r.add(new ContactResolver.Candidate("Paul Mbewe Mobile Money", "0965089992"));
        r.add(new ContactResolver.Candidate("Paul Mwanza", "0969766298"));
        r.add(new ContactResolver.Candidate("Paul Mysol", "0965422623"));
        r.add(new ContactResolver.Candidate("Paul Nawa SA SA TRUCKERS", "0977149325"));
        r.add(new ContactResolver.Candidate("Chanda Mwila", "0955111222"));
        return r;
    }

    @Test
    public void misheardFirstNameStillFindsTheContactViaTheSurname() {
        // The real failure: recognizer heard "Port Chanda" for "Paul Chanda".
        List<ContactResolver.Candidate> got = ContactResolver.fuzzyRank("Port Chanda", contacts());
        assertFalse(got.isEmpty());
        assertEquals("Paul Chanda Mapalo", got.get(0).name);
        assertFalse(got.get(0).exact); // never auto-selected: the user is asked to confirm
    }

    @Test
    public void fullMatchBeatsPartialMatches() {
        List<ContactResolver.Candidate> got = ContactResolver.fuzzyRank("Paul Chanda", contacts());
        assertEquals(1, got.size());
        assertEquals("Paul Chanda Mapalo", got.get(0).name);
        assertTrue(got.get(0).full);
        assertTrue(got.get(0).exact);
    }

    @Test
    public void otherRecognizerGuessIsUsedAndAlwaysNeedsConfirmation() {
        List<ContactResolver.Candidate> got = ContactResolver.matchWithAlternatives(
                "Port Chanda", Arrays.asList("Paul Chanda", "Pot Chanda"), contacts());
        assertEquals("Paul Chanda Mapalo", got.get(0).name);
        assertEquals(1, got.size());
        assertFalse(got.get(0).exact);
    }

    @Test
    public void primaryFullMatchIsKeptWithoutAlternatives() {
        List<ContactResolver.Candidate> got = ContactResolver.matchWithAlternatives(
                "Paul Chanda", Arrays.asList("Port Chanda"), contacts());
        assertEquals(1, got.size());
        assertTrue(got.get(0).exact);
    }

    @Test
    public void unrelatedNameStillFindsNothing() {
        assertTrue(ContactResolver.fuzzyRank("Zebediah Quark", contacts()).isEmpty());
    }

    @Test
    public void singleWordMisspellingStillWorks() {
        List<ContactResolver.Candidate> got = ContactResolver.fuzzyRank("Chand", contacts());
        assertEquals("Chanda Mwila", got.get(0).name);
    }

    @Test
    public void alternativesOnlyApplyToTheirOwnTranscript() {
        RecognitionAlternatives.set(Arrays.asList("send 50 to port chanda", "send 50 to paul chanda"));
        assertEquals(1, RecognitionAlternatives.othersFor("Send 50 to Port Chanda").size());
        assertTrue(RecognitionAlternatives.othersFor("something else typed").isEmpty());
    }
}
