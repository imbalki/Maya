package app.maya;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.regex.Pattern;

public final class SmallFaultDecisionsTest {
    public static void main(String[] args) {
        Object[][] pin = {
            {"Set pincode", "", 0, true}, {"postal PIN code", "", 0, true},
            {"postcode", "", 0, true}, {"ZIP", "", 0, true},
            {"Check delivery at PIN code", "", 0, true}, {"PIN code", "delivery address", 0, true},
            {"PIN code", "", 6, true}, {"PIN code", "", 0, false},
            {"Enter UPI PIN code", "delivery", 6, false}, {"Enter PIN to confirm delivery", "delivery", 6, false},
            {"Delivery OTP", "delivery", 6, false}, {"Enter 6 digit PIN", "delivery", 6, false},
            {"pincode password", "delivery", 6, false}, {"Set pincode", "Enter UPI PIN", 6, false},
            {"Set pincode", "Sign in to continue", 6, false}
        };
        for (Object[] row : pin) {
            boolean got = PostalPin.allows((String) row[0], (String) row[1], "https://croma.example/product", true, false, false, (int) row[2]);
            if (got != (boolean) row[3]) throw new AssertionError(row[0] + ": " + got);
        }
        if (!ShopNames.PATTERN.matcher("com.example.croma").find()) throw new AssertionError("electronics shop");
        if (!PostalPin.allows("Set pincode", "delivery", "https://croma.example/product", true, false, false, 6)) throw new AssertionError("product header login ignored");
        if (PostalPin.allows("Set pincode", "", "https://croma.example/checkout/payment", true, false, false, 6)
                || PostalPin.allows("Set pincode", "", "https://shop.example/signin", true, false, false, 6)
                || PostalPin.allows("Set pincode", "", "", true, true, false, 6)
                || PostalPin.allows("Set pincode", "", "", false, false, false, 6)
                || PostalPin.allows("Set pincode", "", "", true, false, true, 6)
                || !PostalPin.secretField("Enter OTP", false)) throw new AssertionError("safety context");
        if (PostalPin.secretField("Coupon code", false) || PostalPin.secretField("Card offers", false)) throw new AssertionError("unrelated field");
        if (PostalPin.allows("Set pincode", "Enter card details", "https://croma.example/item", true, false, false, 6)) throw new AssertionError("nearby card form");
        if (!PostalPin.allows("Set pincode", "", "https://unknown.example/item", true, false, false, 6)) throw new AssertionError("job shop");
        Pattern bg = Pattern.compile("(?i)in the background|without (?:opening )?(?:any )?apps|don't open (?:any )?apps");
        String request = "price in Amazon and Flipkart; open Flipkart and check; if Amazon isn't installed, check it in the background";
        check(true, request, "Amazon", bg); check(false, request, "Flipkart", bg);
        for (String join : new String[]{" and ", " or ", ", ", " & "}) {
            request = "check Amazon" + join + "Croma in the background";
            check(true, request, "Amazon", bg); check(true, request, "Croma", bg);
        }
        for (String global : new String[]{"don't open apps", "don't open any apps", "without apps", "without opening apps", "without opening any apps"}) {
            check(true, global + "; open Amazon", "Amazon", bg);
        }
        check(true, "check Amazon, Flipkart and Croma in the background", "Amazon", bg);
        check(true, "check Amazon, Flipkart and Croma in the background", "Flipkart", bg);
        check(true, "check Amazon, Flipkart and Croma in the background", "Croma", bg);
        check(false, "open Amazon; check Amazon and Flipkart in the background", "Amazon", bg);
        check(true, "open Amazon; check Amazon and Flipkart in the background", "Flipkart", bg);
        check(true, "if Croma isn't installed, check it in the background; open Flipkart", "Croma", bg);
        check(false, "if Croma isn't installed, check it in the background; open Flipkart", "Flipkart", bg);
        check(true, "check prices in the background", "Amazon", bg);
        check(true, "check Reliance Digital in the background", "Reliance Digital", bg);
        check(false, "check Amazon.in in the background. Open Flipkart", "Flipkart", bg);
        check(true, "check Amazon.in in the background. Open Flipkart", "Amazon", bg);
        check(true, "prices on Amazon and Flipkart. Do it in the background", "Flipkart", bg);
        check(false, "open Amazon; check Amazon in the background", "Amazon", bg);
        if (!"maya".equals(ReminderPlace.route(true, "maya", false)) || !"clock".equals(ReminderPlace.route(true, "clock", false))
                || !"calendar".equals(ReminderPlace.route(true, "calendar", false)) || !"maya".equals(ReminderPlace.route(true, "clock", true))
                || !"maya".equals(ReminderPlace.route(false, "clock", false))) throw new AssertionError("reminder routing");
        Calendar now = Calendar.getInstance(); now.set(2030, Calendar.MAY, 1, 8, 0, 0); now.set(Calendar.MILLISECOND, 0);
        long at = AlarmCheck.nextTime(now.getTimeInMillis(), 9, 0, Collections.emptyList());
        if (!AlarmCheck.matches(at, at) || AlarmCheck.matches(at, at - 60000) || AlarmCheck.matches(at, 0)) throw new AssertionError("alarm comparison");
        int tomorrow = now.get(Calendar.DAY_OF_WEEK) % 7 + 1;
        long weekly = AlarmCheck.nextTime(now.getTimeInMillis(), 9, 0, Arrays.asList(tomorrow));
        if (weekly <= at) throw new AssertionError("repeating alarm day");
        System.out.println("SmallFaultDecisionsTest passed");
    }
    private static void check(boolean expected, String request, String shop, Pattern bg) {
        boolean got = BackgroundIntent.applies(request, shop, bg);
        if (got != expected) throw new AssertionError(request + " / " + shop + ": " + got);
    }
}
