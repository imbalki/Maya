package app.maya;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/** Conservative classification of a postal control and its immediate form. */
final class PostalPin {
    private static final Pattern SECRET = Pattern.compile("(?iu)\\b(upi|atm|mpin|otp|one[ -]?time|card|password|passcode|passphrase|cvv|security code|verification code|card pin|lock pin|sign[ -]?in|log[ -]?in)\\b");
    private static final Pattern SECRET_FIELD = Pattern.compile("(?iu)\\b(password|passcode|passphrase|otp|one[ -]?time|verification code)\\b");
    private PostalPin() {}
    static boolean allows(String control, String nearby, String url, boolean shop, boolean password, boolean money, int maxLength) {
        if (password || money || !shop || unsafePath(url)) return false;
        String c = control == null ? "" : control.toLowerCase(Locale.ROOT).replace('_', ' ');
        String near = nearby == null ? "" : nearby.toLowerCase(Locale.ROOT);
        if (SECRET.matcher(c + " " + near).find()) return false;
        if (Pattern.compile("\\b(pin|code)\\b").matcher(c).find()
                && !Pattern.compile("\\b(pin\\s*code|postal pin|postcode|zip code)\\b").matcher(c).find()) return false;
        if (Pattern.compile("\\b(pincode|postal pin|postcode|zip|delivery (?:location|area))\\b").matcher(c).find()) return true;
        if (!Pattern.compile("\\bpin\\s+code\\b").matcher(c).find()) return false;
        return Pattern.compile("\\b(delivery|address|location|area|pincode)\\b").matcher(c + " " + near).find() || maxLength == 6;
    }
    static boolean unsafePath(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            String path = new URI(url).getPath();
            return path != null && Pattern.compile("(?i)(?:^|[/_-])(login|signin|sign-in|checkout|payment|pay)(?:$|[/_.-])").matcher(path).find();
        } catch (Exception e) { return true; }
    }
    static boolean secretField(String hint, boolean password) {
        return password || (hint != null && SECRET_FIELD.matcher(hint).find());
    }
}
