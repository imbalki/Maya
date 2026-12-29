package app.maya.g2p;

import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text to its spoken form. A port of kittenml's tts_norm.py. With indian=true it also reads rupees (lakh, crore),
 * day/month/year dates and 10-digit mobile numbers, and no longer turns "5 in the morning" into "inches".
 * Every literal brace and bracket is escaped: Android's regex engine is stricter than the PC's.
 */
final class Normalizer {
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July",
            "August", "September", "October", "November", "December"};
    private static final String[] UNITS = ("khz kilohertz,mhz megahertz,ghz gigahertz,mph miles_per_hour,"
            + "kph kilometres_per_hour,hrs hours,mins minutes,secs seconds,lbs pounds,km kilometres,mi miles,"
            + "cm centimetres,mm millimetres,kg kilograms,lb pounds,oz ounces,ml millilitres,ft feet,in inches,"
            + "hr hours,min minutes,sec seconds,ms milliseconds,gb gigabytes,mb megabytes,kb kilobytes,"
            + "tb terabytes,hz hertz,kw kilowatts,l litres").split(",");
    private static final String[] ABBREV = ("mr Mister,mrs Missus,ms Miss,dr Doctor,prof Professor,rev Reverend,"
            + "hon Honourable,ext extension,approx approximately,vs versus,est estimated,dept department,"
            + "univ university,fig figure,eq equation,ref reference,vol volume,incl including,excl excluding,"
            + "min minimum,max maximum,avg average,mt mount,ft fort,appt appointment,pp pages,jr Junior,sr Senior,"
            + "inc Incorporated,ltd Limited,corp Corporation,mins minutes,hrs hours,wks weeks,yrs years").split(",");
    private static final String[] DAYS = ("Mon Monday,Tue Tuesday,Tues Tuesday,Wed Wednesday,Weds Wednesday,"
            + "Thu Thursday,Thur Thursday,Thurs Thursday,Fri Friday,Sat Saturday,Sun Sunday,Jan January,"
            + "Feb February,Mar March,Apr April,Jun June,Jul July,Aug August,Sep September,Sept September,"
            + "Oct October,Nov November,Dec December").split(",");
    private static final String[][] SYMBOLS = {{"%", " percent "}, {"&", " and "}, {"@", " at "}, {"+", " plus "},
            {"=", " equals "}, {"×", " times "}, {"÷", " divided by "}, {"<", " less than "},
            {">", " greater than "}, {"~", " about "}, {"°", " degrees "}, {"€", " euros "},
            {"£", " pounds "}, {"¥", " yen "}, {"©", " copyright "}, {"™", " trademark "},
            {"§", " section "}};
    private static final String ROMAN = "i ii iii iv v vi vii viii ix x xi xii";

    private final boolean indian;
    private final String unitPattern;

    Normalizer(boolean indian) {
        this.indian = indian;
        StringBuilder b = new StringBuilder();
        for (int len = 4; len > 0; len--) {
            for (String u : UNITS) {
                String k = u.substring(0, u.indexOf(' '));
                if (k.length() == len) b.append(b.length() == 0 ? "" : "|").append(k);
            }
        }
        unitPattern = b.toString();
    }

    private static final int CI = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static String sub(String s, String regex, Function<Matcher, String> f) {
        return sub(s, Pattern.compile(regex), f);
    }

    private static String sub(String s, Pattern p, Function<Matcher, String> f) {
        Matcher m = p.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(f.apply(m)));
        m.appendTail(out);
        return out.toString();
    }

    private static int num(String d) {
        return Integer.parseInt(d);
    }

    private static String card(String d) {
        return Numbers.cardinal(d.replace(",", ""));
    }

    private static String yearWords(int y) {
        return y >= 1100 && y <= 2099 ? Numbers.year(y) : Numbers.cardinal(y);
    }

    private static String decimal(String tok) {
        tok = tok.replace(",", "");
        if (!tok.matches(".*[0-9].*")) return tok;
        int dot = tok.indexOf('.');
        if (dot < 0) return card(tok);
        String a = tok.substring(0, dot);
        return card(a.isEmpty() ? "0" : a) + " point " + Numbers.spell(tok.substring(dot + 1));
    }

    private String date(Matcher m, int month, int day, int year) {
        if (month < 1 || month > 12 || day < 1 || day > 31) return m.group();
        if (year < 100) year += year < 50 ? 2000 : 1900;
        if (indian) return Numbers.ordinal(day) + " " + MONTHS[month - 1] + " " + yearWords(year);
        return MONTHS[month - 1] + " " + Numbers.ordinal(day) + ", " + yearWords(year);
    }

    private String dates(String s) {
        s = sub(s, "\\b([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})\\b",
                m -> date(m, num(m.group(2)), num(m.group(3)), num(m.group(1))));
        s = sub(s, "\\b([0-9]{1,2})/([0-9]{1,2})/([0-9]{2,4})\\b", m -> {
            int a = num(m.group(1)), b = num(m.group(2)), y = num(m.group(3));
            return indian && b <= 12 ? date(m, b, a, y) : date(m, a, b, y);
        });
        return sub(s, Pattern.compile("\\b(" + String.join("|", MONTHS) + ")\\s+([0-9]{1,2}),?\\s+([0-9]{4})\\b", CI),
                m -> m.group(1) + " " + Numbers.ordinal(num(m.group(2))) + ", " + yearWords(num(m.group(3))));
    }

    /** The am/pm group may swallow a sentence's full stop; put it back. */
    private static String keepDot(Matcher m, String whole, String out) {
        if (!m.group().endsWith(".")) return out;
        String rest = whole.substring(m.end()), t = rest.trim();
        if (t.isEmpty() || (Character.isWhitespace(rest.charAt(0)) && Character.isUpperCase(t.charAt(0)))) return out + ".";
        return out;
    }

    private static String times(String s) {
        final String whole = s;
        return sub(s, Pattern.compile("\\b([0-9]{1,2}):([0-9]{2})(?:\\s*([ap]\\.?m\\.?))?", CI), m -> {
            int h = num(m.group(1)), mi = num(m.group(2));
            String ampm = m.group(3) == null ? "" : m.group(3).toLowerCase(), suffix = "";
            if (h > 23 || mi > 59) return m.group();
            if (!ampm.isEmpty()) suffix = ampm.startsWith("a") ? " AM" : " PM";
            else if (h == 0) {
                h = 12;
                suffix = " AM";
            }
            String spoken;
            if (mi == 0) {
                spoken = suffix.isEmpty() ? Numbers.cardinal(h) + " o'clock" : Numbers.cardinal(h <= 12 ? h : h - 12);
            } else {
                spoken = Numbers.cardinal(h <= 12 || suffix.isEmpty() ? h : h - 12) + (mi < 10 ? " oh " : " ")
                        + Numbers.cardinal(mi);
            }
            return keepDot(m, whole, spoken + suffix);
        });
    }

    private static String bareHour(String s) {
        final String whole = s;
        return sub(s, Pattern.compile("\\b([0-9]{1,2})\\s*([ap])\\.?m\\.?(?![a-z])", CI), m -> {
            int h = num(m.group(1));
            if (h < 1 || h > 12) return m.group();
            return keepDot(m, whole, Numbers.cardinal(h) + " " + (m.group(2).equalsIgnoreCase("a") ? "AM" : "PM"));
        });
    }

    private static String phones(String s) {
        return sub(s, "\\b(?:\\+?1[-.\\s]?)?(?:\\([0-9]{3}\\)|[0-9]{3})[-.\\s][0-9]{3}[-.\\s]?[0-9]{0,4}\\b", m -> {
            String d = m.group().replaceAll("[^0-9]", "");
            if (d.length() < 7 || d.length() > 11) return m.group();
            StringBuilder out = new StringBuilder();
            int i = 0;
            if (d.length() == 11 && d.charAt(0) == '1') {
                out.append("one");
                i = 1;
            }
            int[][] groups = {{i, i + 3}, {i + 3, i + 6}, {i + 6, d.length()}};
            for (int[] g : groups) {
                if (g[0] < d.length()) {
                    if (out.length() > 0) out.append(", ");
                    out.append(Numbers.spell(d.substring(g[0], Math.min(g[1], d.length()))));
                }
            }
            return out.toString();
        });
    }

    /** Indian grouping: crore and lakh, then ordinary thousands. */
    private static String lakhs(long n) {
        StringBuilder b = new StringBuilder();
        if (n >= 10_000_000) {
            b.append(lakhs(n / 10_000_000)).append(" crore");
            n %= 10_000_000;
        }
        if (n >= 100_000) {
            b.append(b.length() == 0 ? "" : " ").append(Numbers.cardinal(n / 100_000)).append(" lakh");
            n %= 100_000;
        }
        if (n > 0 || b.length() == 0) b.append(b.length() == 0 ? "" : " ").append(Numbers.cardinal(n));
        return b.toString();
    }

    private static String rupees(String s) {
        Pattern p = Pattern.compile("(?:₹|\\bRs\\.?|\\bINR\\b)\\s?([0-9](?:[0-9,]*[0-9])?)(?:\\.([0-9]+))?"
                + "(?:\\s?(lakhs|lakh|crores|crore|thousand|million|billion|k)\\b)?(?:\\s?/-)?", CI);
        return sub(s, p, m -> {
            String whole = m.group(1).replace(",", ""), part = m.group(2), scale = m.group(3);
            if (whole.length() > 15) return m.group();
            long n = Long.parseLong(whole);
            if (scale != null) {
                if (scale.equalsIgnoreCase("k")) scale = "thousand";
                return Numbers.cardinal(n) + (part == null ? "" : " point " + Numbers.spell(part)) + " "
                        + scale.toLowerCase() + " rupees";
            }
            String out = lakhs(n) + (n == 1 ? " rupee" : " rupees");
            if (part != null) {
                int paise = num((part + "0").substring(0, 2));
                if (paise > 0) out += " and " + Numbers.cardinal(paise) + " paise";
            }
            return out;
        });
    }

    private static String money(String s) {
        return sub(s, "\\$\\s?([0-9][0-9,]*(?:\\.[0-9]+)?)(?:\\s?([KkMmBbTt])\\b)?", m -> {
            String amt = m.group(1).replace(",", "");
            int dot = amt.indexOf('.');
            String d = dot < 0 ? amt : amt.substring(0, dot);
            if (m.group(2) != null) {
                String whole = card(d);
                if (dot >= 0 && !amt.substring(dot + 1).matches("0+")) {
                    whole += " point " + Numbers.spell(amt.substring(dot + 1));
                }
                String mag = "thousand million billion trillion".split(" ")["kmbt".indexOf(m.group(2).toLowerCase())];
                return whole + " " + mag + " dollars";
            }
            String dollars = card(d) + " dollar" + (d.equals("1") ? "" : "s");
            if (dot < 0) return dollars;
            int c = num((amt.substring(dot + 1) + "00").substring(0, 2));
            return c == 0 ? dollars : dollars + " and " + Numbers.cardinal(c) + " cent" + (c == 1 ? "" : "s");
        });
    }

    private static String fractions(String s) {
        return sub(s, "\\b([0-9]{1,3})/([0-9]{1,3})\\b", m -> {
            int a = num(m.group(1)), b = num(m.group(2));
            String known = a == 1 && b == 2 ? "a half" : a == 1 && b == 3 ? "a third" : a == 2 && b == 3 ? "two thirds"
                    : a == 1 && b == 4 ? "a quarter" : a == 3 && b == 4 ? "three quarters"
                    : a == 1 && b == 8 ? "an eighth" : null;
            if (known != null) return known;
            if (b == 0) return m.group();
            return Numbers.cardinal(a) + " " + Numbers.ordinal(b) + (a != 1 ? "s" : "");
        });
    }

    private String units(String s) {
        final Pattern p = Pattern.compile("\\b([0-9][0-9,]*(?:\\.[0-9]+)?)(\\s?)(" + unitPattern + ")\\b", CI);
        s = sub(s, p, m -> {
            String n = m.group(1), unit = m.group(3).toLowerCase(), word = null;
            if (indian && !m.group(2).isEmpty() && (unit.equals("in") || unit.equals("l") || unit.equals("mi"))) {
                return m.group();
            }
            for (String u : UNITS) if (u.startsWith(unit + " ")) word = u.substring(unit.length() + 1).replace('_', ' ');
            if ((n.equals("1") || n.equals("1.0")) && word.endsWith("s")) word = word.replaceAll("s+$", "");
            return decimal(n) + " " + word;
        });
        return sub(s, "([-−]?[0-9.]+)\\s?°\\s?([CF])\\b", m -> {
            String raw = m.group(1);
            boolean neg = raw.charAt(0) == '-' || raw.charAt(0) == '−';
            return (neg ? "minus " : "") + decimal(neg ? raw.substring(1) : raw) + " degrees "
                    + (m.group(2).equalsIgnoreCase("C") ? "Celsius" : "Fahrenheit");
        });
    }

    private static String abbrev(String s) {
        s = s.replaceAll("\\bSt\\.\\s+(?=[A-Z])", "Saint ").replaceAll("\\bSt\\.(?=\\s*$)", "Street.")
                .replaceAll("\\bSt\\.(?=\\s*[\"'\\)])", "Street.").replaceAll("\\bSt\\.(?!\\s+[A-Z])", "Street")
                .replaceAll("\\bAve\\.", "Avenue").replaceAll("\\bRd\\.", "Road").replaceAll("\\bBlvd\\.", "Boulevard")
                .replaceAll("\\bNo\\.\\s*(?=[0-9])", "number ").replaceAll("\\bNos\\.\\s*(?=[0-9])", "numbers ");
        for (String d : DAYS) {
            String[] kv = d.split(" ");
            s = s.replaceAll("\\b" + kv[0] + "\\.", kv[1]);
        }
        for (String a : ABBREV) {
            String[] kv = a.split(" ");
            s = Pattern.compile("\\b" + kv[0] + "\\.", CI).matcher(s).replaceAll(kv[1]);
        }
        return s;
    }

    private static String ci(String s, String regex, String with) {
        return Pattern.compile(regex, CI).matcher(s).replaceAll(with);
    }

    String normalize(String text) {
        String s = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC);
        s = s.replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"')
                .replace("—", " - ").replace("–", "-").replace("…", "...");
        s = s.replaceAll("https?://\\S+|www\\.\\S+", " link ");
        s = s.replaceAll("\\b[A-Za-z0-9_.+-]+@[A-Za-z0-9_-]+\\.[A-Za-z0-9_.]+\\b", " email address ");
        s = ci(s, "\\be\\.\\s?g\\.", "for example,");
        s = ci(s, "\\bi\\.\\s?e\\.", "that is,");
        s = ci(s, "\\betc\\.", "etcetera");
        s = ci(s, "\\bvs\\.?\\b", "versus");
        if (indian) s = rupees(s);
        s = dates(s);
        s = times(s);
        s = bareHour(s);
        if (indian) {
            s = sub(s, "(?<![0-9A-Za-z])(?:\\+91[- ]?)?([6-9][0-9]{4})[- ]?([0-9]{5})(?![0-9])",
                    m -> Numbers.spell(m.group(1)) + ", " + Numbers.spell(m.group(2)));
        }
        s = phones(s);
        s = money(s);
        s = sub(s, "\\b([0-9]+)\\.([0-9]+)\\.([0-9]+)\\b",
                m -> card(m.group(1)) + " point " + card(m.group(2)) + " point " + card(m.group(3)));
        s = fractions(s);
        s = sub(s, "\\b([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([KMBT])\\b", m -> decimal(m.group(1)) + " "
                + "thousand million billion trillion".split(" ")["KMBT".indexOf(m.group(2))]);
        s = units(s);
        s = abbrev(s);
        s = sub(s, Pattern.compile("\\b((?:chapter|section|part|volume|book|act|phase|appendix|world war|type|class"
                + "|figure|table|step|stage))\\s+([IVX]{1,4})\\b", CI), m -> {
            int i = java.util.Arrays.asList(ROMAN.split(" ")).indexOf(m.group(2).toLowerCase());
            return i < 0 ? m.group() : m.group(1) + " " + Numbers.cardinal(i + 1);
        });
        s = sub(s, Pattern.compile("\\b([0-9]+)(?:st|nd|rd|th)\\b", CI), m -> m.group(1).length() > 18 ? m.group()
                : Numbers.ordinal(Long.parseLong(m.group(1))));
        s = sub(s, "\\b([0-9]+)\\s?[-–—]\\s?([0-9]+)\\b", m -> card(m.group(1)) + " to " + card(m.group(2)));
        for (String[] kv : SYMBOLS) s = s.replace(kv[0], kv[1]);
        s = s.replaceAll("(?<![A-Za-z0-9_.])[-−]([0-9])", "minus $1");
        s = sub(s, "\\b[0-9][0-9,]*(?:\\.[0-9]+)?\\b", m -> {
            String t = m.group();
            if (t.matches("[0-9]{4}") && num(t) >= 1100 && num(t) <= 2099) return Numbers.year(num(t));
            return decimal(t);
        });
        s = s.replace(":", ",");
        s = s.replaceAll("[_*`^|\\\\/\\[\\]\\{\\}<>]", " ");
        s = s.replaceAll("\\s+([.,!?;])", "$1");
        s = s.replaceAll("([.,!?;])(?=[^\\s\"',.!?;])", "$1 ");
        return s.replaceAll("\\s{2,}", " ").trim();
    }
}
