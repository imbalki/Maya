package app.maya.g2p;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * English text to the phoneme ids of KittenTTS 2 mini and nano, with no Python, spaCy or espeak.
 * Text normaliser, then misaki's dictionaries, then CMUdict, then a small BART. Pure Java, not thread safe.
 */
public final class G2p {
    /** One stretch of speech. join says how it connects to the next: sentence, comma, word or end. */
    public static final class Piece {
        public String text, join, phonemes;
        public long[] ids;
    }

    private static final int MAX_CHARS = 300, MAX_WORDS_UNCUT = 10;
    private static final String PUNCTS = ";:,.!?—…\"“”";
    private static final String CONSONANTS = "bdfhjklmnpstvwzðŋɡɹɾʃʒʤʧθ";
    private static final Pattern SUBTOKEN = Pattern.compile("^['‘’]+|\\p{Lu}(?=\\p{Lu}\\p{Ll})|(?:^-)?(?:[0-9]?[,.]?[0-9])+"
            + "|[\\-_]+|['‘’]{2,}|\\p{L}*?(?:['‘’]\\p{L})*?\\p{Ll}(?=\\p{Lu})|\\p{L}+(?:['‘’]\\p{L})*"
            + "|[^\\-_\\p{L}'‘’0-9]|['‘’]+$");

    private final Normalizer normalizer;
    private final Lexicon lexicon;
    private final Table cmu;
    private final Bart bart;
    private final Map<Character, Integer> vocab = new HashMap<>();
    private final Map<String, String> memo = new HashMap<>();

    /** @param indian read rupees, day/month dates and mobile numbers the Indian way */
    public G2p(Source files, boolean indian) throws IOException {
        normalizer = new Normalizer(indian);
        lexicon = new Lexicon(new Table(Source.read(files, "gold.tsv")), new Table(Source.read(files, "silver.tsv")));
        cmu = new Table(Source.read(files, "cmu.tsv"));
        bart = new Bart(Source.read(files, "bart.bin"),
                new String(Source.read(files, "bart.txt"), StandardCharsets.UTF_8));
        for (String line : new String(Source.read(files, "vocab.tsv"), StandardCharsets.UTF_8).split("\n")) {
            int tab = line.lastIndexOf('\t');
            vocab.put(line.charAt(0), Integer.parseInt(line.substring(tab + 1)));
        }
    }

    public String normalize(String text) {
        return normalizer.normalize(text);
    }

    // ---- words the dictionaries lack ------------------------------------------------------------

    private String cmuWord(String word) {
        String w = word.toLowerCase(), p = cmu.get(w);
        if (p != null) return p;
        if (w.endsWith("'s")) {
            String stem = cmu.get(w.substring(0, w.length() - 2));
            if (stem != null) {
                char c = stem.charAt(stem.length() - 1);
                return stem + ("ptkfθ".indexOf(c) >= 0 ? "s" : "szʃʒʧʤ".indexOf(c) >= 0 ? "ᵻz" : "z");
            }
        }
        return null;
    }

    private String oneWord(String word) {
        String p = cmuWord(word);
        if (p == null && word.indexOf('-') >= 0) {
            List<String> parts = new ArrayList<>();
            for (String s : word.split("-")) if (!s.isEmpty()) parts.add(oneWord(s));
            return String.join(" ", parts);
        }
        if (p != null) return p;
        String m = memo.get(word);
        if (m == null) {
            m = bart.say(word).replace('ɾ', 'T').replace('ʔ', 't');
            if (memo.size() > 2000) memo.clear();
            memo.put(word, m);
        }
        return m;
    }

    private static String strip(String s, String chars) {
        int a = 0, b = s.length();
        while (a < b && chars.indexOf(s.charAt(a)) >= 0) a++;
        while (b > a && chars.indexOf(s.charAt(b - 1)) >= 0) b--;
        return s.substring(a, b);
    }

    private String fallback(String text) {
        String t = text.replace("ø", "o").replace("Ø", "O").replace("ß", "ss").replace("æ", "ae").replace("Æ", "AE")
                .replace("œ", "oe").replace("Œ", "OE").replace("ł", "l").replace("Ł", "L").replace("đ", "d")
                .replace("Đ", "D").replace('’', '\'');
        t = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
        Matcher m = Pattern.compile("([0-9]+)|([" + bart.graphemes().replace("-", "\\-") + "]+)|(.)", Pattern.DOTALL)
                .matcher(t);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            if (m.group(1) != null) {
                for (String d : Numbers.spell(m.group(1)).split(" ")) out.add(oneWord(d));
            } else if (m.group(2) != null) {
                String w = strip(m.group(2), "'-.");
                if (!w.isEmpty()) out.add(oneWord(w));
            }
        }
        out.removeIf(String::isEmpty);
        return out.isEmpty() ? null : String.join(" ", out);
    }

    // ---- misaki's sentence handling -------------------------------------------------------------

    private static final class Word {
        String text, tag, space, ps;
        boolean head = true, prespace;
    }

    private static Lexicon.Context next(Lexicon.Context ctx, String ps, String text, String tag) {
        Boolean vowel = ctx.futureVowel;
        if (ps != null) {
            for (int i = 0; i < ps.length(); i++) {
                char c = ps.charAt(i);
                boolean punct = ";:,.!?—…".indexOf(c) >= 0;
                if (punct || Lexicon.VOWELS.indexOf(c) >= 0 || CONSONANTS.indexOf(c) >= 0) {
                    vowel = punct ? null : Lexicon.VOWELS.indexOf(c) >= 0;
                    break;
                }
            }
        }
        return new Lexicon.Context(vowel, text.equals("to") || text.equals("To")
                || text.equals("TO") && (tag.equals("TO") || tag.equals("IN")));
    }

    private static Word merge(List<Word> g, int from, int to) {
        Word w = new Word();
        StringBuilder t = new StringBuilder();
        int best = -1;
        for (int i = from; i < to; i++) {
            Word x = g.get(i);
            t.append(x.text).append(i < to - 1 ? x.space : "");
            int weight = 0;
            for (char c : x.text.toCharArray()) weight += Character.toLowerCase(c) == c ? 1 : 2;
            if (weight > best) {
                best = weight;
                w.tag = x.tag;
            }
        }
        w.text = t.toString();
        w.space = g.get(to - 1).space;
        w.head = g.get(from).head;
        return w;
    }

    private static boolean junk(String s) {
        for (int i = 0; i < s.length(); i++) if ("',-._‘’/".indexOf(s.charAt(i)) < 0) return false;
        return true;
    }

    private static int weight(String ps) {
        int n = 0;
        for (char c : ps.toCharArray()) n += "AIOQWYʤʧ".indexOf(c) >= 0 ? 2 : 1;
        return n;
    }

    /** Settle spacing and stress inside a group written without spaces. */
    private static void resolve(List<Word> g) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < g.size(); i++) b.append(g.get(i).text).append(i < g.size() - 1 ? g.get(i).space : "");
        String text = b.toString();
        boolean alpha = false, digit = false, other = false;
        for (char c : text.toCharArray()) {
            if ("',-._‘’/".indexOf(c) >= 0) continue;
            if (Character.isLetter(c)) alpha = true;
            else if (c >= '0' && c <= '9') digit = true;
            else other = true;
        }
        boolean prespace = text.contains(" ") || text.contains("/")
                || (alpha ? 1 : 0) + (digit ? 1 : 0) + (other ? 1 : 0) > 1;
        for (int i = 0; i < g.size(); i++) {
            Word w = g.get(i);
            if (w.ps == null) {
                if (i == g.size() - 1 && w.text.length() == 1 && PUNCTS.indexOf(w.text.charAt(0)) >= 0
                        && "\"“”".indexOf(w.text.charAt(0)) < 0) w.ps = w.text;
                else if (junk(w.text)) w.ps = "";
            } else if (i > 0) {
                w.prespace = prespace;
            }
        }
        if (prespace) return;
        List<int[]> ix = new ArrayList<>(); // {has primary, weight, index}
        int primaries = 0;
        for (int i = 0; i < g.size(); i++) {
            String p = g.get(i).ps;
            if (p == null || p.isEmpty()) continue;
            int has = p.indexOf('ˈ') >= 0 ? 1 : 0;
            primaries += has;
            ix.add(new int[]{has, weight(p), i});
        }
        if (ix.size() == 2 && g.get(ix.get(0)[2]).text.length() == 1) {
            Word w = g.get(ix.get(1)[2]);
            w.ps = Lexicon.applyStress(w.ps, -0.5);
            return;
        }
        if (ix.size() < 2 || primaries <= (ix.size() + 1) / 2) return;
        ix.sort((x, y) -> x[0] != y[0] ? x[0] - y[0] : x[1] != y[1] ? x[1] - y[1] : x[2] - y[2]);
        for (int i = 0; i < ix.size() / 2; i++) {
            Word w = g.get(ix.get(i)[2]);
            w.ps = Lexicon.applyStress(w.ps, -0.5);
        }
    }

    private static String punctPhonemes(Word w) {
        if (w.tag.equals("-LRB-")) return "(";
        if (w.tag.equals("-RRB-")) return ")";
        if (w.tag.equals("``")) return "“";
        if (w.tag.equals("''")) return "”";
        StringBuilder b = new StringBuilder();
        for (char c : w.text.toCharArray()) if (PUNCTS.indexOf(c) >= 0) b.append(c);
        return b.toString();
    }

    private static boolean isPunctTag(String t) {
        return t.equals(".") || t.equals(",") || t.equals("-LRB-") || t.equals("-RRB-") || t.equals("``")
                || t.equals("''") || t.equals(":") || t.equals("$") || t.equals("#");
    }

    private String english(String text) {
        List<List<Word>> groups = new ArrayList<>();
        List<Word> open = null;
        for (Tagger.Token tk : Tagger.tokenize(text)) {
            Matcher m = SUBTOKEN.matcher(tk.text);
            List<Word> subs = new ArrayList<>();
            while (m.find()) {
                Word w = new Word();
                w.text = m.group();
                w.tag = tk.tag;
                w.space = "";
                subs.add(w);
            }
            if (subs.isEmpty()) continue;
            subs.get(subs.size() - 1).space = tk.space;
            for (Word w : subs) {
                if (w.tag.equals(":") && (w.text.equals("-") || w.text.equals("–"))) w.ps = "—";
                else if (isPunctTag(w.tag) && !w.text.matches("[A-Za-z]+")) w.ps = punctPhonemes(w);
                if (w.ps != null) {
                    List<Word> one = new ArrayList<>();
                    one.add(w);
                    groups.add(one);
                    open = null;
                } else if (open != null && open.get(open.size() - 1).space.isEmpty()) {
                    w.head = false;
                    open.add(w);
                } else {
                    List<Word> g = new ArrayList<>();
                    g.add(w);
                    groups.add(g);
                    open = w.space.isEmpty() ? g : null;
                }
            }
        }
        Lexicon.Context ctx = new Lexicon.Context(null, false);
        for (int n = groups.size() - 1; n >= 0; n--) {
            List<Word> g = groups.get(n);
            if (g.size() == 1) {
                Word w = g.get(0);
                if (w.ps == null) w.ps = lexicon.say(w.text, w.tag, w.head, ctx);
                if (w.ps == null) w.ps = fallback(w.text);
                ctx = next(ctx, w.ps, w.text, w.tag);
                continue;
            }
            int left = 0, right = g.size();
            boolean useFallback = false;
            while (left < right) {
                boolean done = false;
                for (int i = left; i < right; i++) done |= g.get(i).ps != null;
                Word m = done ? null : merge(g, left, right);
                String ps = m == null ? null : lexicon.say(m.text, m.tag, m.head, ctx);
                if (ps != null) {
                    g.get(left).ps = ps;
                    for (int i = left + 1; i < right; i++) g.get(i).ps = "";
                    ctx = next(ctx, ps, m.text, m.tag);
                    right = left;
                    left = 0;
                } else if (left + 1 < right) {
                    left++;
                } else {
                    Word w = g.get(--right);
                    if (w.ps == null) {
                        if (junk(w.text)) w.ps = "";
                        else {
                            useFallback = true;
                            break;
                        }
                    }
                    left = 0;
                }
            }
            if (useFallback) {
                g.get(0).ps = fallback(merge(g, 0, g.size()).text);
                for (int i = 1; i < g.size(); i++) g.get(i).ps = "";
            } else {
                resolve(g);
            }
        }
        StringBuilder out = new StringBuilder();
        for (List<Word> g : groups) {
            if (g.size() == 1) {
                if (g.get(0).ps != null) out.append(g.get(0).ps);
            } else {
                StringBuilder p = new StringBuilder();
                for (Word w : g) {
                    if (w.prespace && p.length() > 0 && p.charAt(p.length() - 1) != ' ' && w.ps != null && !w.ps.isEmpty()) {
                        p.append(' ');
                    }
                    if (w.ps != null) p.append(w.ps);
                }
                out.append(p);
            }
            out.append(g.get(g.size() - 1).space);
        }
        return out.toString().replace('ɾ', 'T').replace('ʔ', 't').trim();
    }

    /** Phonemes of already normalised text, keeping only symbols the model has. */
    public String phonemes(String spoken) {
        String ps = english(spoken);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ps.length(); i++) {
            char c = ps.charAt(i);
            if (c != 'ʉ' && vocab.containsKey(c)) b.append(c);
        }
        return b.toString();
    }

    /** Token ids as the models take them: 0, phonemes, 10, 0. */
    public long[] ids(String phonemes) {
        List<Integer> ids = new ArrayList<>();
        ids.add(0);
        for (char c : phonemes.toCharArray()) {
            if (vocab.containsKey(c)) ids.add(vocab.get(c));
            else if (c == '(' || c == ')') ids.add(vocab.get(','));
        }
        ids.add(10);
        ids.add(0);
        long[] out = new long[ids.size()];
        for (int i = 0; i < out.length; i++) out[i] = ids.get(i);
        return out;
    }

    // ---- cutting a reply into pieces ------------------------------------------------------------

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?…])\\s+");
    private static final String JOINERS = " and but so to for with on at in from that because when if or ";

    private static Piece piece(String text, String join) {
        Piece p = new Piece();
        p.text = text;
        p.join = join;
        return p;
    }

    /** Fill in the phonemes and ids of one piece. Done piece by piece so only the first one delays the sound. */
    public Piece sound(Piece p) {
        p.phonemes = phonemes(p.text);
        p.ids = ids(p.phonemes);
        return p;
    }
    /**
     * Where to cut a long first sentence so sound starts sooner: {characters in the first part, 1 if at a comma}.
     * First comma after at least two words; otherwise before a joining word after 4 to 6 words; otherwise after 5.
     */
    private static int[] earlyCut(String s) {
        String[] words = s.split(" ");
        if (words.length <= MAX_WORDS_UNCUT) return null;
        int length = 0;
        for (int i = 0; i < words.length - 3 && i < 9; i++) {
            length += words[i].length() + (i > 0 ? 1 : 0);
            if (i >= 1 && words[i].endsWith(",")) return new int[]{length, 1};
        }
        int at = 5;
        for (int i = 4; i <= 6; i++) {
            if (JOINERS.contains(" " + words[i].toLowerCase() + " ")) {
                at = i;
                break;
            }
        }
        return new int[]{String.join(" ", java.util.Arrays.copyOfRange(words, 0, at)).length(), 0};
    }

    /** A reply as pieces to speak one after another (call sound() on each): sentences, the first optionally cut early. */
    public List<Piece> pieces(String text, boolean early) {
        List<String> sentences = new ArrayList<>();
        for (String s : SENTENCE_END.split(normalize(text))) if (!s.trim().isEmpty()) sentences.add(s.trim());
        List<Piece> out = new ArrayList<>();
        for (int i = 0; i < sentences.size(); i++) {
            String s = sentences.get(i), end = i == sentences.size() - 1 ? "end" : "sentence";
            int[] cut = early && i == 0 ? earlyCut(s) : null;
            if (cut != null) {
                out.add(piece(s.substring(0, cut[0]), cut[1] == 1 ? "comma" : "word"));
                s = s.substring(cut[0]).trim();
            }
            // one over-long sentence: cut at spaces
            while (s.length() > MAX_CHARS) {
                int k = s.lastIndexOf(' ', MAX_CHARS);
                if (k <= 0) k = MAX_CHARS;
                out.add(piece(s.substring(0, k), "word"));
                s = s.substring(k).trim();
            }
            out.add(piece(s, end));
        }
        return out;
    }
}
