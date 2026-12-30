package app.maya;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java rules against opening accounts, signing up, or using throwaway email services without an explicit
 * card in this job naming the site and address. Used by {@link Guard}, {@link Tools}, {@link BrowserTools}, and
 * {@link McpServer}'s {@code /notes?account} one-shot check for shell hooks.
 */
final class AccountGuard {
    static final String REFUSAL = "BLOCKED: Maya does not open accounts, sign up, or use throwaway email services "
            + "without explicit approval. Use a way without an account (such as maya-share for web pages), or call "
            + "confirm first naming the exact site and email address.";

    /** How long an explicit account confirm stays valid within the same run (10 min). */
    static final long GRANT_MS = 600_000L;

    /** Per-run one-shot grants (key = run token or caller key -> granted epoch ms). */
    private static final Map<String, Long> ONE_SHOT = new ConcurrentHashMap<>();

    /** Known throwaway / disposable email domains and APIs. */
    private static final Pattern THROWAWAY_MAIL = Pattern.compile(
            "(?i)(?:^|[\\s\"'/@:=.,(])(?:[a-z0-9-]+\\.)*(?:"
                    + "mail\\.tm|mail\\.gw|1secmail\\.(?:com|org|net)|"
                    + "guerrillamail\\.(?:com|org|net|biz|de|info)|sharklasers\\.com|grr\\.la|"
                    + "temp-?mail\\.(?:org|com|plus|ninja|io)|tempmailo\\.com|tempr\\.email|"
                    + "10minutemail\\.(?:com|net)|mailinator\\.com|yopmail\\.com|"
                    + "dispostable\\.com|trashmail\\.(?:com|net|org|de)|maildrop\\.cc|"
                    + "getnada\\.com|inboxkitten\\.com|mohmal\\.com|throwawaymail\\.com|"
                    + "fakeinbox\\.com|burnermail\\.io|mailnesia\\.com|mytemp\\.email|"
                    + "emailondeck\\.com|dropmail\\.me|harakirimail\\.com|mailcatch\\.com|"
                    + "moakt\\.com|emailfake\\.com|generator\\.email"
                    + ")(?=$|[\\s\"'/:?#),;])");

    /** Hosting, deploy and cloud CLIs where login/signup/register/adduser opens or enters an account. */
    private static final Pattern CLI_AUTH = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`])(?:npx\\s+(?:-y\\s+)?|pnpx\\s+|bunx\\s+)?"
                    + "(?:surge|netlify|vercel|now|firebase|wrangler|fly|flyctl|heroku|railway|render|"
                    + "supabase|gh|glab|npm|pnpm|yarn|docker|twine|cargo|gem|aws|gcloud|az|doctl|"
                    + "neocities|tiiny|expo|eas|ngrok|cloudflared)"
                    + "(?:\\s+(?:auth|account|accounts|sso|config|user))*"
                    + "\\s+(?:login|log-in|signin|sign-in|signup|sign-up|register|adduser|create-account|sso\\s+login)\\b");

    /** Hosting CLIs invoked with piped/inline email or password env vars (e.g. printf 'a@b\npw' | surge). */
    private static final Pattern HOSTING_CLI = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`])(?:npx\\s+(?:-y\\s+)?|pnpx\\s+|bunx\\s+)?"
                    + "(?:surge|netlify|vercel|neocities|firebase|heroku|flyctl|wrangler|render|railway)(?:\\s|$)");
    private static final Pattern HOSTING_ENV_CRED = Pattern.compile(
            "(?i)\\b(?:SURGE_LOGIN|SURGE_PASSWORD|NETLIFY_AUTH_TOKEN|VERCEL_TOKEN|NEOCITIES_USER|NEOCITIES_PASS)\\s*=");

    /** Network/script commands posting credentials to a signup/register/login endpoint. */
    private static final Pattern NET_CLIENT = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`])(?:curl|wget|http|https|python3?|node|ruby|php)\\b");
    private static final Pattern AUTH_ENDPOINT = Pattern.compile(
            "(?i)(?:/(?:api/)?(?:v\\d+/)?(?:auth/)?(?:signup|sign-up|register|registration|create[-_]?account|accounts|users|login|sign-?in)\\b"
                    + "|\\b(?:signup|sign-up|register|create[-_]?account)\\b)");
    private static final Pattern EMAIL_PAT = Pattern.compile(
            "(?i)\\b([a-z0-9._%+-]{1,64}@[a-z0-9.-]{1,120}\\.[a-z]{2,15})\\b");
    private static final Pattern PASSWORD_HINT = Pattern.compile(
            "(?i)(?:password|passwd|passphrase|--pass\\b|\"pass\"|'pass'|\\bpass\\s*[=:])");
    private static final Pattern QUERY_CREDS = Pattern.compile(
            "(?i)[?&](?:email|mail|user|username)=[^&\\s]+.*?(?:password|passwd|pass)=[^&\\s]+"
                    + "|[?&](?:password|passwd|pass)=[^&\\s]+.*?(?:email|mail|user|username)=[^&\\s]+");

    /** Summary of a confirm card that explicitly speaks of opening/creating an account or signing up/logging in. */
    private static final Pattern CONFIRM_ACCOUNT = Pattern.compile(
            "(?iu)\\b(?:open(?:ing)?\\s+an?\\s+account|create(?:ing)?\\s+(?:an?|new|free)?\\s*account|"
                    + "make\\s+an?\\s+account|sign(?:ing)?\\s*-?\\s*up|regist(?:er|ering|ration)|"
                    + "log(?:ging)?\\s*-?\\s*in|sign(?:ing)?\\s*-?\\s*in|"
                    + "throwaway\\s+(?:e?mail|address)|temp(?:orary)?\\s+(?:e?mail|address)|"
                    + "account\\s+(?:on|at|with))\\b");
    private static final Pattern SITE_HINT = Pattern.compile(
            "(?i)(?:\\b[a-z0-9][a-z0-9-]{0,61}\\.(?:com|org|net|io|dev|app|sh|page|place|co|ai|me|xyz|site|cloud|gg|tv|in|uk|de|fr)\\b"
                    + "|\\b(?:on|at)\\s+[a-z0-9][a-z0-9._-]{1,40}\\b)");
    private static final Pattern PHONE_ADDR = Pattern.compile("(?:\\+\\d[\\d\\s-]{6,15}\\d)");

    /** Press-guard labels for Sign up / Create account / Register buttons (and localized equivalents). */
    private static final Pattern SIGNUP_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:(?:continue|proceed|go)\\s+to\\s+|free\\s+)?"
                    + "(?:sign\\s*-?\\s*up|create\\s+(?:an?\\s+|my\\s+|your\\s+|new\\s+|free\\s+)?account|"
                    + "open\\s+(?:an?\\s+|new\\s+|free\\s+)?account|make\\s+(?:an?\\s+|new\\s+)?account|"
                    + "register(?:\\s+(?:now|free|account|here|with\\b))?|"
                    + "s['’]inscrire|cr[eé]er\\s+un\\s+compte|registrieren|konto\\s+erstellen|"
                    + "registrarse|crear\\s+(?:una\\s+)?cuenta|registrati|crea\\s+(?:un\\s+)?account|"
                    + "साइन\\s*अप|खाता\\s*बनाएं|रजिस्टर|பதிவு\\s*செய்|கணக்கு\\s*உருவாக்கு)"
                    + "(?![\\p{L}\\p{M}])");
    private static final Pattern SIGNUP_ID = Pattern.compile(
            "(?i)\\b(?:sign\\s*up|signup|create\\s*account|open\\s*account|register)\\b");
    private static final Pattern NOT_SIGNUP_ID = Pattern.compile(
            "(?i)\\b(?:cancel|close|dismiss|back|no|undo|sign\\s*in|signin|log\\s*in|login|help|info|learn|privacy|terms)\\b");

    private AccountGuard() {
    }

    /** True when text references a known throwaway / disposable email service. */
    static boolean isThrowawayMail(String text) {
        return text != null && THROWAWAY_MAIL.matcher(text).find();
    }

    /**
     * True when a shell command attempts to use a throwaway-mail service, run a hosting/cloud CLI login or signup,
     * pipe credentials into a hosting CLI, or POST signup/login credentials via curl/wget/python/node.
     * Normal commands (git, package installs, maya-share, reading docs, file ops) return false.
     */
    static boolean shellNeedsAccountApproval(String cmd) {
        if (cmd == null) return false;
        String s = cmd.trim();
        if (s.isEmpty()) return false;
        if (isThrowawayMail(s)) return true;
        if (CLI_AUTH.matcher(s).find()) return true;
        if (HOSTING_ENV_CRED.matcher(s).find()) return true;
        if (HOSTING_CLI.matcher(s).find()) {
            boolean hasEmail = EMAIL_PAT.matcher(s).find();
            boolean hasPipeOrCred = s.contains("|") || s.contains("<<<") || s.contains("<<")
                    || PASSWORD_HINT.matcher(s).find() || s.toLowerCase(Locale.ROOT).contains("expect");
            if (hasEmail && hasPipeOrCred) return true;
        }
        if (NET_CLIENT.matcher(s).find() && AUTH_ENDPOINT.matcher(s).find()) {
            boolean hasEmail = EMAIL_PAT.matcher(s).find();
            boolean hasPass = PASSWORD_HINT.matcher(s).find();
            if (hasEmail || hasPass) return true;
        }
        return false;
    }

    /**
     * True when a web-fetch URL targets a known throwaway-mail service or passes both email and password in a
     * signup/register query string. Reading normal pages or documentation about accounts returns false.
     */
    static boolean webFetchNeedsAccountApproval(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (u.isEmpty()) return false;
        if (isThrowawayMail(u)) return true;
        return AUTH_ENDPOINT.matcher(u).find() && QUERY_CREDS.matcher(u).find();
    }

    /** True when a confirm summary is about opening an account, signing up, logging in, or using a throwaway email. */
    static boolean isAccountConfirmSummary(String summary) {
        return summary != null && CONFIRM_ACCOUNT.matcher(summary).find();
    }

    /**
     * True only when the confirm card explicitly says it opens/uses an account AND names both the site and the
     * address (email or phone). A yes to publish or to use a site returns false.
     */
    static boolean grantsAccountOnce(String summary) {
        if (!isAccountConfirmSummary(summary)) return false;
        boolean hasAddress = EMAIL_PAT.matcher(summary).find() || PHONE_ADDR.matcher(summary).find();
        String withoutEmail = EMAIL_PAT.matcher(summary).replaceAll(" ");
        boolean hasSite = SITE_HINT.matcher(withoutEmail).find();
        return hasAddress && hasSite;
    }

    /** Records a one-shot account approval for this run after the user tapped yes on an explicit confirm card. */
    static boolean approveOnce(String runKey, String summary) {
        return approveOnce(runKey, summary, System.currentTimeMillis());
    }

    static boolean approveOnce(String runKey, String summary, long nowMs) {
        if (runKey == null || runKey.isEmpty() || !grantsAccountOnce(summary)) return false;
        ONE_SHOT.put(runKey, nowMs);
        return true;
    }

    /** Consumes the one-shot account approval for this run if present and fresh; returns true at most once. */
    static boolean consumeOnce(String runKey) {
        return consumeOnce(runKey, System.currentTimeMillis());
    }

    static boolean consumeOnce(String runKey, long nowMs) {
        if (runKey == null || runKey.isEmpty()) return false;
        Long grantedAt = ONE_SHOT.remove(runKey);
        return grantedAt != null && nowMs - grantedAt >= 0 && nowMs - grantedAt < GRANT_MS;
    }

    static void forgetRun(String runKey) {
        if (runKey != null && !runKey.isEmpty()) ONE_SHOT.remove(runKey);
    }

    static void clearForTests() {
        ONE_SHOT.clear();
    }

    /** True for Sign up / Create account / Register button labels (<= 60 chars, anchored at start). */
    static boolean isSignUpLabel(String label) {
        if (label == null) return false;
        String l = label.trim();
        if (l.isEmpty() || l.length() > 60) return false;
        return SIGNUP_LABEL.matcher(l).find();
    }

    /** True for Sign up / Create account / Register view/element IDs (ignoring cancel/back/sign-in). */
    static boolean isSignUpId(String label, String id) {
        if (id == null || id.trim().isEmpty()) return false;
        String w = id.toLowerCase(Locale.ROOT).replaceAll("[-_./:\\s]+", " ").trim();
        if (NOT_SIGNUP_ID.matcher(w).find()) return false;
        if (label != null && NOT_SIGNUP_ID.matcher(label.toLowerCase(Locale.ROOT)).lookingAt()) return false;
        return SIGNUP_ID.matcher(w).find();
    }

    /** First valid email address in the given text, or null. */
    static String extractEmail(String text) {
        if (text == null || text.isEmpty()) return null;
        Matcher m = EMAIL_PAT.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** First visible email address among candidate strings, or null. */
    static String pickEmail(String... candidates) {
        if (candidates == null) return null;
        for (String c : candidates) {
            String e = extractEmail(c);
            if (e != null) return e;
        }
        return null;
    }

    /** First visible email address in an iterable of screen texts, or null. */
    static String findVisibleEmail(Iterable<String> texts) {
        if (texts == null) return null;
        for (String t : texts) {
            String e = extractEmail(t);
            if (e != null) return e;
        }
        return null;
    }

    /** One-card text for a Sign up / Create account / Register press: says it opens an account, where, and address if visible. */
    static String signUpCard(String where, String address) {
        String w = Guard.cleanText(where);
        if ("?".equals(w)) w = null;
        String a = extractEmail(address);
        if (a == null) {
            String raw = Guard.cleanText(address);
            if (raw != null && PHONE_ADDR.matcher(raw).matches()) a = raw;
        }
        StringBuilder b = new StringBuilder("Open an account");
        if (w != null) b.append(" on ").append(w);
        if (a != null) b.append(" with ").append(a);
        return b.toString();
    }
}
