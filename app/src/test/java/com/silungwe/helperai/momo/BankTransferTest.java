package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;

import org.junit.Test;

/** Part 11: natural-language bank transfers, aliases, live-menu matching. */
public class BankTransferTest {

    private final BankDirectory dir = BankDirectory.defaults();

    private BankTransferIntent parse(String s) {
        return BankTransferParser.parse(s, dir);
    }

    private static void amount(String want, BankTransferIntent t) {
        assertNotNull(t.amount);
        assertEquals(0, new BigDecimal(want).compareTo(t.amount));
    }

    // ------------------------------------------------------------ the commands from the spec

    @Test
    public void sendK50ToZanaco() {
        BankTransferIntent t = parse("Send K50 to Zanaco.");
        assertNotNull(t);
        assertEquals("ZANACO", t.bank.id);
        amount("50", t);
        assertNull(t.accountNumber);
        assertEquals(Arrays.asList("account_number"), t.missingFields());
    }

    @Test
    public void sendK100ToAbsa() {
        BankTransferIntent t = parse("Send K100 to Absa.");
        assertEquals("ABSA_BANK_ZAMBIA", t.bank.id);
        amount("100", t);
    }

    @Test
    public void transfer500ToStanbic() {
        BankTransferIntent t = parse("Transfer 500 to Stanbic");
        assertEquals("STANBIC_BANK_ZAMBIA", t.bank.id);
        amount("500", t);
    }

    @Test
    public void send200KwachaToFnb() {
        BankTransferIntent t = parse("Send 200 kwacha to FNB");
        assertEquals("FNB_ZAMBIA", t.bank.id);
        amount("200", t);
    }

    @Test
    public void pay1000ToIndoZambiaBank() {
        BankTransferIntent t = parse("Pay 1000 to Indo Zambia Bank");
        assertEquals("INDO_ZAMBIA_BANK", t.bank.id);
        amount("1000", t);
    }

    @Test
    public void withAccountNumbers() {
        BankTransferIntent a = parse("Send K250 to Zanaco account 123456789");
        assertEquals("ZANACO", a.bank.id);
        amount("250", a);
        assertEquals("123456789", a.accountNumber);
        assertTrue(a.missingFields().isEmpty());

        BankTransferIntent b = parse("Transfer K75 to Absa account 987654321");
        assertEquals("ABSA_BANK_ZAMBIA", b.bank.id);
        amount("75", b);
        assertEquals("987654321", b.accountNumber);

        BankTransferIntent c = parse("Send 200 to Absa account 123456789");
        assertEquals("123456789", c.accountNumber);
        amount("200", c);
        assertTrue(c.toJson().contains("\"missing_fields\":[]"));
    }

    @Test
    public void otherPhrasings() {
        BankTransferIntent a = parse("Transfer 200 to my Zanaco account");
        assertEquals("ZANACO", a.bank.id);
        amount("200", a);
        assertNull(a.accountNumber);

        BankTransferIntent b = parse("Send K500 to this Absa account 123456789");
        assertEquals("123456789", b.accountNumber);
        amount("500", b);

        BankTransferIntent c = parse("I want to pay someone at Stanbic K250");
        assertEquals("STANBIC_BANK_ZAMBIA", c.bank.id);
        amount("250", c);
    }

    // ------------------------------------------------------------ aliases and exclusions

    @Test
    public void aliasesResolveToOneCanonicalBank() {
        assertEquals("ZANACO", dir.resolve("Zambia National Commercial Bank").id);
        assertEquals("ABSA_BANK_ZAMBIA", dir.resolve("barclays").id);
        assertEquals("ABSA_BANK_ZAMBIA", dir.resolve("Barclays Zambia").id);
        assertEquals("FNB_ZAMBIA", dir.resolve("First National Bank").id);
        assertEquals("STANDARD_CHARTERED_ZAMBIA", dir.resolve("standard chartered").id);
    }

    @Test
    public void unlistedNamesAreNotInvented() {
        assertNull(dir.resolve("Bank of Zambia"));   // the central bank, not a retail bank
        assertNull(dir.resolve("Atlas Mara"));
        assertNull(dir.resolve("some random words"));
    }

    @Test
    public void aliasesCanBeLearnedAtRuntime() {
        BankDirectory d = BankDirectory.defaults();
        assertNull(d.resolve("zanaco xpress"));
        assertTrue(d.learnAlias("zanaco xpress", "ZANACO"));
        assertEquals("ZANACO", d.resolve("send 10 to zanaco xpress").id);
        assertFalse(d.learnAlias("whatever", "NO_SUCH_BANK"));
    }

    @Test
    public void notBankTransfers() {
        assertNull(parse("send an email to Absa"));
        assertNull(parse("Send 200 to 0966733314 on Airtel."));   // mobile money
        assertNull(parse("send K50 to 0971234567"));
        assertNull(parse("Send 100 to Sharon"));
        assertNull(parse("what is the weather"));
    }

    // ------------------------------------------------------------ account numbers vs amounts

    @Test
    public void accountNumbersAreNeverTheAmount() {
        BankTransferIntent t = parse("Send K50 to Zanaco 4590800100181");
        assertEquals("4590800100181", t.accountNumber);
        amount("50", t);
        BankTransferIntent big = parse("Send 100000 to Zanaco");
        amount("100000", big);
        assertNull(big.accountNumber);
    }

    @Test
    public void accountAnswers() {
        assertEquals("123456789", BankTransferParser.parseAccountAnswer("123456789"));
        assertEquals("459080010018", BankTransferParser.parseAccountAnswer("the account is 4590 8001 0018"));
        assertNull(BankTransferParser.parseAccountAnswer("hello"));
        assertNull(BankTransferParser.parseAccountAnswer("1234"));
    }

    // ------------------------------------------------------------ context updates

    @Test
    public void changingBankAndAmountKeepsTheRest() {
        assertEquals("ABSA_BANK_ZAMBIA",
                BankTransferParser.parseBankChange("Actually use Absa instead of Zanaco", dir).id);
        assertEquals("STANBIC_BANK_ZAMBIA", BankTransferParser.parseBankChange("switch to Stanbic", dir).id);
        assertNull(BankTransferParser.parseBankChange("make it K150", dir));
        assertEquals(0, new BigDecimal("150").compareTo(
                TransactionUpdates.parse("Change the amount to K150").newAmount));
    }

    // ------------------------------------------------------------ live menu matching, never hardcoded

    private static UssdScreen screen(String text) {
        return UssdScreenParser.parse(text, true, false);
    }

    @Test
    public void bankOptionNumberComesFromTheLiveScreen() {
        BankDirectory.Bank zanaco = dir.byId("ZANACO");
        UssdScreen a = screen("Select Bank\n1. Absa\n2. Zanaco\n3. Stanbic\nn. Next");
        assertEquals(2, BankMenuMatcher.findOption(a, zanaco, dir).number);
        UssdScreen b = screen("Select Bank\n1. Stanbic\n2. Absa\n3. Zanaco\nn. Next");
        assertEquals(3, BankMenuMatcher.findOption(b, zanaco, dir).number);
        assertTrue(BankMenuMatcher.hasNextPage(b));
    }

    @Test
    public void missingOrAmbiguousBankIsNeverGuessed() {
        BankDirectory.Bank fnb = dir.byId("FNB_ZAMBIA");
        UssdScreen page1 = screen("Select Bank\n1. Absa\n2. Zanaco\nn. Next");
        assertNull(BankMenuMatcher.findOption(page1, fnb, dir));
        UssdScreen dup = screen("Select Bank\n1. Zanaco\n2. Zanaco Bank");
        assertNull(BankMenuMatcher.findOption(dup, dir.byId("ZANACO"), dir));
        UssdScreen page2 = screen("Select Bank\n12. Citibank\n13. UBA\nb. Back");
        assertFalse(BankMenuMatcher.hasNextPage(page2));
        assertEquals(13, BankMenuMatcher.findOption(page2, dir.byId("UBA_ZAMBIA"), dir).number);
    }

    // ------------------------------------------------------------ PIN safety

    @Test
    public void pinSlangForKwachaIsNotParsedAndStaysBlockedByThePinGuard() {
        assertNull(parse("Send 50 pin to Indo Zambia Bank"));
        assertTrue(TransactionIntentParser.looksLikePin("Send 50 pin to Indo Zambia Bank"));
        assertTrue(TransactionIntentParser.looksLikePin("my pin is 1234"));
    }
}
