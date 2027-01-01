package app.maya;

import java.util.Locale;
import java.util.regex.Pattern;

/** Conservative classification of a control, never of a password-marked Android field. */
final class PostalPin {
    private PostalPin() {}
    static boolean allows(String control, String page, String app, boolean password, boolean money, int maxLength) {
        if (password || money) return false;
        String c = control == null ? "" : control.toLowerCase(Locale.ROOT).replace('_', ' ');
        String p = page == null ? "" : page.toLowerCase(Locale.ROOT);
        String a = app == null ? "" : app.toLowerCase(Locale.ROOT);
        if (!Pattern.compile("\\b(amazon|flipkart|myntra|ajio|meesho|walmart|ebay|target|aliexpress)\\b").matcher(a).find()) return false;
        if (Pattern.compile("\\b(upi|atm|mpin|otp|password|passcode|passphrase|cvv|security code|verification code|card pin|lock pin|payment|pay now|checkout|sign[ -]?in|log[ -]?in)\\b").matcher(c + " " + p).find()) return false;
        if (Pattern.compile("\\b(pin|code)\\b").matcher(c).find()
                && !Pattern.compile("\\b(pin\\s*code|postal pin|postcode|zip code)\\b").matcher(c).find()) return false;
        if (Pattern.compile("\\b(pincode|postal pin|postcode|zip|delivery (?:location|area))\\b").matcher(c).find()) return true;
        if (!Pattern.compile("\\bpin\\s+code\\b").matcher(c).find()) return false;
        return Pattern.compile("\\b(delivery|address|location|area|pincode)\\b").matcher(c).find() || maxLength == 6;
    }
}
