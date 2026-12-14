package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Prefix fixtures come from the ZICTA national numbering plan (ITU Operational Bulletin of
 * 28.IX.2022; Wikipedia "Telephone numbers in Zambia"): 95/75 Zamtel, 96/76 MTN, 97/77 Airtel,
 * 98 Beeline. The 55/56/57 ranges are only REPORTED (ITU communication 24.XII.2024 via secondary
 * sources), so they are asserted as MEDIUM confidence, never HIGH.
 */
public class NetworkDetectorTest {

    private final ZambiaNetworkDetector d = new ZambiaNetworkDetector(NumberPrefixTable.defaults());

    @Test
    public void normalisesEveryCommonFormat() {
        String want = "+260971234567";
        assertEquals(want, ZambiaNetworkDetector.normalize("0971234567"));
        assertEquals(want, ZambiaNetworkDetector.normalize("097 123 4567"));
        assertEquals(want, ZambiaNetworkDetector.normalize("+260971234567"));
        assertEquals(want, ZambiaNetworkDetector.normalize("+260 97 123 4567"));
        assertEquals(want, ZambiaNetworkDetector.normalize("260971234567"));
        assertEquals(want, ZambiaNetworkDetector.normalize("00260971234567"));
        assertEquals(want, ZambiaNetworkDetector.normalize("971234567"));
    }

    @Test
    public void rejectsNonMobileOrMalformed() {
        assertNull(ZambiaNetworkDetector.normalize("0211234567")); // Lusaka landline
        assertNull(ZambiaNetworkDetector.normalize("12345"));
        assertNull(ZambiaNetworkDetector.normalize(null));
        assertNull(ZambiaNetworkDetector.normalize("+44 7911 123456"));
    }

    @Test
    public void airtelPrefixes() {
        for (String n : new String[]{"0971234567", "0771234567"}) {
            ZambiaNetworkDetector.Result r = d.detect(n);
            assertEquals(MobileNetwork.AIRTEL, r.predictedNetwork);
            assertEquals(NumberPrefixTable.Confidence.HIGH, r.confidence);
            assertEquals(ZambiaNetworkDetector.Verification.PREFIX_PREDICTION, r.verification);
        }
    }

    @Test
    public void mtnPrefixes() {
        assertEquals(MobileNetwork.MTN, d.detect("0961234567").predictedNetwork);
        assertEquals(MobileNetwork.MTN, d.detect("+260761234567").predictedNetwork);
    }

    @Test
    public void zamtelPrefixes() {
        assertEquals(MobileNetwork.ZAMTEL, d.detect("0951234567").predictedNetwork);
        assertEquals(MobileNetwork.ZAMTEL, d.detect("0751234567").predictedNetwork);
    }

    @Test
    public void newerRangesAreOnlyMediumConfidence() {
        ZambiaNetworkDetector.Result r = d.detect("0571234567");
        assertEquals(MobileNetwork.AIRTEL, r.predictedNetwork);
        assertEquals(NumberPrefixTable.Confidence.MEDIUM, r.confidence);
    }

    @Test
    public void unknownPrefixIsUnknown() {
        ZambiaNetworkDetector.Result r = d.detect("0911234567");
        assertEquals(MobileNetwork.UNKNOWN, r.predictedNetwork);
        assertEquals(NumberPrefixTable.Confidence.NONE, r.confidence);
        assertEquals(ZambiaNetworkDetector.Verification.UNKNOWN, r.verification);
        assertEquals("+260911234567", r.normalizedNumber);
    }

    @Test
    public void unsupportedOperatorIsNamedButNotPredicted() {
        ZambiaNetworkDetector.Result r = d.detect("0981234567");
        assertEquals(MobileNetwork.UNKNOWN, r.predictedNetwork);
        assertEquals("Beeline", r.operatorLabel);
    }

    @Test
    public void explicitNetworkBeatsThePrefix() {
        // 096 is allocated to MTN, but the user said Airtel (e.g. the number was ported).
        ZambiaNetworkDetector.Result prefix = d.detect("0966733314");
        assertEquals(MobileNetwork.MTN, prefix.predictedNetwork);
        ZambiaNetworkDetector.Result r = d.resolve("0966733314", MobileNetwork.AIRTEL);
        assertEquals(MobileNetwork.AIRTEL, r.predictedNetwork);
        assertEquals(ZambiaNetworkDetector.Verification.USER_EXPLICIT, r.verification);
        assertTrue(r.prefixDisagrees);
    }

    @Test
    public void verifiedNumberBeatsPrefixButNotTheUser() {
        d.recordVerifiedNetwork("0966733314", MobileNetwork.AIRTEL);
        assertEquals(MobileNetwork.AIRTEL, d.detect("0966733314").predictedNetwork);
        assertEquals(ZambiaNetworkDetector.Verification.VERIFIED_SOURCE, d.detect("0966733314").verification);
        assertEquals(MobileNetwork.MTN, d.resolve("0966733314", MobileNetwork.MTN).predictedNetwork);
    }

    @Test
    public void noExplicitNetworkFallsBackToPrefix() {
        ZambiaNetworkDetector.Result r = d.resolve("0971234567", MobileNetwork.UNKNOWN);
        assertEquals(MobileNetwork.AIRTEL, r.predictedNetwork);
        assertFalse(r.prefixDisagrees);
    }

    @Test
    public void overridesAreConfigurableAndMalformedRowsAreSkipped() {
        NumberPrefixTable t = NumberPrefixTable.defaults();
        int n = t.applyOverrides("# comment\n58,AIRTEL,MEDIUM,test source\nbad line\n99,NOPE,HIGH\n7,MTN,HIGH\n");
        assertEquals(1, n);
        assertEquals(MobileNetwork.AIRTEL, new ZambiaNetworkDetector(t).detect("0581234567").predictedNetwork);
    }

    @Test
    public void jsonShapeMatchesTheSpec() {
        String j = d.detect("0971234567").toJson();
        assertTrue(j.contains("\"normalized_number\":\"+260971234567\""));
        assertTrue(j.contains("\"predicted_network\":\"AIRTEL\""));
        assertTrue(j.contains("\"confidence\":\"HIGH\""));
        assertTrue(j.contains("\"verification_status\":\"PREFIX_PREDICTION\""));
    }

    @Test
    public void legacyPrefixHintStillWorks() {
        assertEquals(MobileNetwork.AIRTEL, PhoneNumbers.prefixHint("0971234567"));
        assertEquals(MobileNetwork.UNKNOWN, PhoneNumbers.prefixHint("0911234567"));
        assertEquals(MobileNetwork.UNKNOWN, PhoneNumbers.prefixHint(null));
    }
}
