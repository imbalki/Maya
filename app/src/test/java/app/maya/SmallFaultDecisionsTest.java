package app.maya;

import java.util.regex.Pattern;

public final class SmallFaultDecisionsTest {
    public static void main(String[] args) {
        Object[][] pin = {
            {"Set pincode", "", 0, true}, {"postal PIN code", "", 0, true},
            {"postcode", "", 0, true}, {"ZIP", "", 0, true},
            {"Check delivery at PIN code", "", 0, true}, {"PIN code delivery address", "", 0, true},
            {"PIN code", "", 6, true}, {"PIN code", "", 0, false},
            {"Enter UPI PIN code", "delivery", 6, false}, {"Enter PIN to confirm delivery", "delivery", 6, false},
            {"Delivery OTP", "delivery", 6, false}, {"Enter 6 digit PIN", "delivery", 6, false},
            {"pincode password", "delivery", 6, false}, {"Set pincode", "sign in", 6, false},
            {"Set pincode", "payment", 6, false}
        };
        for (Object[] row : pin) {
            boolean got = PostalPin.allows((String) row[0], (String) row[1], "amazon", false, false, (int) row[2]);
            if (got != (boolean) row[3]) throw new AssertionError(row[0] + ": " + got);
        }
        if (PostalPin.allows("Set pincode", "", "amazon", true, false, 6)
                || PostalPin.allows("Set pincode", "", "amazon", false, true, 6)
                || PostalPin.allows("Set pincode", "", "unknown", false, false, 6)) throw new AssertionError("safety context");
        Pattern bg = Pattern.compile("(?i)in the background");
        String request = "price in Amazon and Flipkart; open Flipkart and check; if Amazon isn't installed, check it in the background";
        check(true, request, "Amazon", bg); check(false, request, "Flipkart", bg);
        request = "if Amazon isn't installed, check it in the background; open Flipkart";
        check(true, request, "Amazon", bg); check(false, request, "Flipkart", bg);
        check(true, "check prices in the background", "Amazon", bg);
        check(true, "don't open any apps; check in the background", "Flipkart", bg);
        check(false, "open Amazon; check Amazon in the background", "Amazon", bg);
        check(true, "check Flipkart in the background; open Amazon", "Flipkart", bg);
        check(false, "check Flipkart in the background; open Amazon", "Amazon", bg);
        check(true, "open Flipkart; check Amazon in the background", "Amazon", bg);
        check(false, "open Flipkart; check Amazon in the background", "Flipkart", bg);
        check(true, "if Flipkart isn't installed, check it in the background; open Amazon", "Flipkart", bg);
        check(false, "if Flipkart isn't installed, check it in the background; open Amazon", "Amazon", bg);
        check(true, "compare prices; check in the background", "Flipkart", bg);
        check(true, "don't open any apps; open Amazon; check in the background", "Amazon", bg);
        System.out.println("SmallFaultDecisionsTest passed");
    }
    private static void check(boolean expected, String request, String shop, Pattern bg) {
        boolean got = BackgroundIntent.applies(request, shop, bg);
        if (got != expected) throw new AssertionError(request + " / " + shop + ": " + got);
    }
}
