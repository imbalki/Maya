package app.maya.g2p;

/** English number words, written the way num2words writes them. */
final class Numbers {
    private static final String[] ONES = ("zero one two three four five six seven eight nine ten eleven twelve "
            + "thirteen fourteen fifteen sixteen seventeen eighteen nineteen").split(" ");
    private static final String[] TENS = "x x twenty thirty forty fifty sixty seventy eighty ninety".split(" ");
    private static final String[] BIG = {"", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion"};

    private static String under100(int n) {
        if (n < 20) return ONES[n];
        return TENS[n / 10] + (n % 10 == 0 ? "" : "-" + ONES[n % 10]);
    }

    private static String under1000(int n) {
        if (n < 100) return under100(n);
        return ONES[n / 100] + " hundred" + (n % 100 == 0 ? "" : " and " + under100(n % 100));
    }

    static String cardinal(long n) {
        if (n < 0) return "minus " + cardinal(-n);
        if (n < 1000) return under1000((int) n);
        int top = 0;
        long unit = 1;
        while (top < BIG.length - 1 && n / unit >= 1000) {
            unit *= 1000;
            top++;
        }
        String head = under1000((int) (n / unit)) + " " + BIG[top];
        long rest = n % unit;
        if (rest == 0) return head;
        return head + (rest < 100 ? " and " : ", ") + cardinal(rest);
    }

    /** A digit string of any length; very long ones are read digit by digit. */
    static String cardinal(String digits) {
        String d = digits.replaceFirst("^0+(?=.)", "");
        if (d.length() > 18) return spell(d);
        return cardinal(Long.parseLong(d));
    }

    static String spell(String digits) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            int d = Character.digit(digits.charAt(i), 10);
            if (d < 0) continue;
            if (b.length() > 0) b.append(' ');
            b.append(ONES[d]);
        }
        return b.toString();
    }

    static String ordinal(long n) {
        String c = cardinal(n);
        int cut = Math.max(c.lastIndexOf(' '), c.lastIndexOf('-')) + 1;
        String last = c.substring(cut), out;
        switch (last) {
            case "one": out = "first"; break;
            case "two": out = "second"; break;
            case "three": out = "third"; break;
            case "five": out = "fifth"; break;
            case "eight": out = "eighth"; break;
            case "nine": out = "ninth"; break;
            case "twelve": out = "twelfth"; break;
            default: out = last.endsWith("y") ? last.substring(0, last.length() - 1) + "ieth" : last + "th";
        }
        return c.substring(0, cut) + out;
    }

    static String year(int y) {
        int high = y / 100, low = y % 100;
        if (high == 0 || (high % 10 == 0 && low < 10) || high >= 100) return cardinal(y);
        if (low == 0) return cardinal(high) + " hundred";
        if (low < 10) return cardinal(high) + " oh-" + ONES[low];
        return cardinal(high) + " " + cardinal(low);
    }
}
