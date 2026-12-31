package app.maya;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

    /** Per-run one-shot grant tied to the site and address named on the approved confirm card. */
    private static final class Grant {
        final long grantedAt;
        final String site;
        final String siteName;
        final String address;
        final boolean newAccount;

        Grant(long grantedAt, String site, String siteName, String address, boolean newAccount) {
            this.grantedAt = grantedAt;
            this.site = site;
            this.siteName = siteName;
            this.address = address;
            this.newAccount = newAccount;
        }
    }

    /** Per-run one-shot grants (key = run token or caller key -> approved site/address grant). */
    private static final Map<String, Grant> ONE_SHOT = new ConcurrentHashMap<>();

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

    /** Summary of a confirm card that explicitly speaks of opening/creating a NEW account or signing up/registering.
     *  Plain "sign in" / "log in" does NOT match: a sign-in yes must never count as a yes to creating a new account. */
    private static final Pattern CONFIRM_NEW_ACCOUNT = Pattern.compile(
            "(?iu)\\b(?:open(?:ing)?\\s+(?:an?|new|free)?\\s*account|create(?:ing)?\\s+(?:an?|new|free)?\\s*account|"
                    + "make\\s+(?:an?|new)?\\s*account|sign(?:ing)?\\s*-?\\s*up|regist(?:er|ering|ration)|"
                    + "new\\s+account\\s+(?:on|at|with))\\b");
    /** CLI or HTTP command that explicitly creates a new account (signup/register/adduser/create-account). */
    private static final Pattern CMD_SIGNUP = Pattern.compile(
            "(?i)(?:\\b(?:signup|sign-up|register|registration|adduser|create[-_]?account)\\b)");

    /** Summary of a confirm card that explicitly speaks of opening/creating an account or signing up/logging in. */
    private static final Pattern CONFIRM_ACCOUNT = Pattern.compile(
            "(?iu)\\b(?:open(?:ing)?\\s+(?:an?|new|free)?\\s*account|create(?:ing)?\\s+(?:an?|new|free)?\\s*account|"
                    + "make\\s+(?:an?|new)?\\s*account|sign(?:ing)?\\s*-?\\s*up|regist(?:er|ering|ration)|"
                    + "log(?:ging)?\\s*-?\\s*in|sign(?:ing)?\\s*-?\\s*in|"
                    + "throwaway\\s+(?:e?mail|address)|temp(?:orary)?\\s+(?:e?mail|address)|"
                    + "account\\s+(?:on|at|with))\\b");
    private static final Pattern CARD_DOMAIN_PAT = Pattern.compile(
            "(?i)\\b((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:"
                    + "com|org|net|io|dev|app|sh|page|place|co|ai|me|xyz|site|cloud|gg|tv|in|uk|de|fr|"
                    + "tm|gw|la|cc|email|plus|ninja|info|biz|example))\\b");
    private static final Pattern CARD_PREP_SITE = Pattern.compile(
            "(?i)\\b(?:on|at)\\s+([a-z0-9][a-z0-9._-]{1,62})\\b");
    private static final Pattern URL_HOST_PAT = Pattern.compile(
            "(?i)\\bhttps?://([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+)(?:[:/?#]|$)");
    private static final Pattern CMD_DOMAIN_PAT = Pattern.compile(
            "(?i)(?:^|[\\s\"'(=])([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.(?:[a-z0-9-]+\\.)*(?:"
                    + "com|org|net|io|dev|app|page|place|co|ai|me|xyz|site|cloud|gg|tv|in|uk|de|fr|"
                    + "tm|gw|la|cc|email|plus|ninja|info|biz|example))(?=$|[\\s\"'/:?#),;])");
    private static final Set<String> SITE_STOPWORDS = new HashSet<>(Arrays.asList(
            "the", "an", "this", "that", "my", "your", "our", "its", "any", "one", "site", "web", "website"));
    private static final Set<String> GENERIC_SUBS = new HashSet<>(Arrays.asList(
            "www", "api", "app", "auth", "login", "accounts", "account", "my", "dashboard", "console"));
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

    /** True only when a confirm summary explicitly asks to open/create a NEW account (never plain sign-in). */
    static boolean isNewAccountConfirmSummary(String summary) {
        return summary != null && CONFIRM_NEW_ACCOUNT.matcher(summary).find();
    }

    /** Summary explicitly warns that the email is a throwaway / temporary address. */
    private static final Pattern CONFIRM_THROWAWAY = Pattern.compile(
            "(?iu)\\b(?:throwaway|disposable|temp(?:orary)?)\\s+(?:e?mail|address)\\b");

    /**
     * True only when the confirm card explicitly says it opens/uses an account AND names both the site and the
     * address (email or phone). A throwaway address requires the card to say it is a throwaway address.
     */
    static boolean grantsAccountOnce(String summary) {
        String addr = extractCardAddress(summary);
        if (!isAccountConfirmSummary(summary) || addr == null || extractCardSite(summary) == null) return false;
        return !isThrowawayMail(addr) || CONFIRM_THROWAWAY.matcher(summary).find();
    }

    /** True only when the confirm card explicitly approves creating a NEW account (naming site and address). */
    static boolean grantsNewAccountOnce(String summary) {
        String addr = extractCardAddress(summary);
        if (!isNewAccountConfirmSummary(summary) || addr == null || extractCardSite(summary) == null) return false;
        return !isThrowawayMail(addr) || CONFIRM_THROWAWAY.matcher(summary).find();
    }

    /** Records a one-shot account approval for this run, tied to the site and address named on the confirm card. */
    static boolean approveOnce(String runKey, String summary) {
        return approveOnce(runKey, summary, System.currentTimeMillis());
    }

    static boolean approveOnce(String runKey, String summary, long nowMs) {
        if (runKey == null || runKey.isEmpty() || !isAccountConfirmSummary(summary)) return false;
        String site = extractCardSite(summary);
        String address = extractCardAddress(summary);
        if (site == null || address == null) return false;
        if (isThrowawayMail(address) && !CONFIRM_THROWAWAY.matcher(summary).find()) return false;
        String siteName = siteNameOf(site);
        if (siteName.length() < 2) return false;
        ONE_SHOT.put(runKey, new Grant(nowMs, site, siteName, address, isNewAccountConfirmSummary(summary)));
        return true;
    }

    /**
     * Consumes the one-shot account approval for this run if present, fresh, and matching the site and address
     * named on the approved card. Another site or address in the same job is refused. When a command shows no
     * comparable site or address, the grant is used only if the approved site's name (such as "surge") appears in
     * the command.
     */
    static boolean consumeOnce(String runKey, String command) {
        return consumeOnce(runKey, command, System.currentTimeMillis());
    }

    static boolean consumeOnce(String runKey, String command, long nowMs) {
        if (runKey == null || runKey.isEmpty() || command == null || command.trim().isEmpty()) return false;
        final boolean[] consumed = {false};
        ONE_SHOT.computeIfPresent(runKey, (k, grant) -> {
            if (nowMs - grant.grantedAt < 0 || nowMs - grant.grantedAt >= GRANT_MS) {
                return null;
            }
            if (matchesGrant(grant, command)) {
                consumed[0] = true;
                return null;
            }
            return grant;
        });
        return consumed[0];
    }

    private static String extractCardAddress(String summary) {
        if (summary == null || summary.isEmpty()) return null;
        Matcher em = EMAIL_PAT.matcher(summary);
        if (em.find()) return em.group(1).toLowerCase(Locale.ROOT);
        Matcher pm = PHONE_ADDR.matcher(summary);
        if (pm.find()) return normalizePhone(pm.group());
        return null;
    }

    private static String extractCardSite(String summary) {
        if (summary == null || summary.isEmpty()) return null;
        String withoutEmail = EMAIL_PAT.matcher(summary).replaceAll(" ");
        Matcher dm = CARD_DOMAIN_PAT.matcher(withoutEmail);
        if (dm.find()) return normalizeHost(dm.group(1));
        Matcher pm = CARD_PREP_SITE.matcher(withoutEmail);
        while (pm.find()) {
            String candidate = normalizeHost(pm.group(1));
            if (candidate.length() >= 2 && !SITE_STOPWORDS.contains(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static String normalizeHost(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        while (s.endsWith(".") || s.endsWith(",") || s.endsWith(":") || s.endsWith(";")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.startsWith("www.")) s = s.substring(4);
        return s;
    }

    private static String stripGenericSub(String host) {
        String s = normalizeHost(host);
        while (true) {
            int dot = s.indexOf('.');
            if (dot <= 0) break;
            String head = s.substring(0, dot);
            String rest = s.substring(dot + 1);
            if (rest.indexOf('.') >= 0 && GENERIC_SUBS.contains(head)) {
                s = rest;
            } else {
                break;
            }
        }
        return s;
    }

    private static String siteNameOf(String site) {
        String s = stripGenericSub(site);
        int dot = s.indexOf('.');
        return dot > 0 ? s.substring(0, dot) : s;
    }

    private static String normalizePhone(String raw) {
        return raw == null ? "" : raw.replaceAll("[\\s-]+", "");
    }

    private static Set<String> extractCommandAddresses(String cmd) {
        Set<String> out = new LinkedHashSet<>();
        Matcher em = EMAIL_PAT.matcher(cmd);
        while (em.find()) out.add(em.group(1).toLowerCase(Locale.ROOT));
        Matcher pm = PHONE_ADDR.matcher(cmd);
        while (pm.find()) out.add(normalizePhone(pm.group()));
        return out;
    }

    private static Set<String> extractCommandSites(String cmd) {
        Set<String> out = new LinkedHashSet<>();
        Matcher um = URL_HOST_PAT.matcher(cmd);
        while (um.find()) {
            String h = normalizeHost(um.group(1));
            if (!h.isEmpty()) out.add(h);
        }
        String withoutEmails = EMAIL_PAT.matcher(cmd).replaceAll(" ");
        Matcher dm = CMD_DOMAIN_PAT.matcher(withoutEmails);
        while (dm.find()) {
            String h = normalizeHost(dm.group(1));
            if (!h.isEmpty()) out.add(h);
        }
        return out;
    }

    private static boolean siteMatches(Grant grant, String cmdHost) {
        String g = normalizeHost(grant.site);
        String h = normalizeHost(cmdHost);
        if (g.isEmpty() || h.isEmpty()) return false;
        if (h.equals(g)) return true;
        if (g.contains(".")) {
            if (h.endsWith("." + g) || g.endsWith("." + h)) return true;
            String gb = stripGenericSub(g);
            String hb = stripGenericSub(h);
            return !gb.isEmpty() && gb.equals(hb);
        }
        return siteNameOf(h).equals(g);
    }

    private static boolean containsSiteName(String text, String siteName) {
        if (text == null || siteName == null || siteName.length() < 2) return false;
        Pattern p = Pattern.compile("(?i)(?:^|[^a-z0-9])" + Pattern.quote(siteName) + "(?:$|[^a-z0-9])");
        return p.matcher(text).find();
    }

    private static boolean matchesGrant(Grant grant, String command) {
        if (grant == null || command == null) return false;
        String cmd = command.trim();
        if (cmd.isEmpty()) return false;
        if (isThrowawayMail(cmd) && !isThrowawayMail(grant.address)) return false;
        if (CMD_SIGNUP.matcher(cmd).find() && !grant.newAccount) return false;
        Set<String> cmdAddrs = extractCommandAddresses(cmd);
        for (String addr : cmdAddrs) {
            if (!addr.equals(grant.address)) return false;
        }
        Set<String> cmdSites = extractCommandSites(cmd);
        if (!cmdSites.isEmpty()) {
            for (String site : cmdSites) {
                if (!siteMatches(grant, site)) return false;
            }
            return true;
        }
        String withoutEmails = EMAIL_PAT.matcher(cmd).replaceAll(" ");
        return containsSiteName(withoutEmails, grant.siteName);
    }

    static void forgetRun(String runKey) {
        if (runKey != null && !runKey.isEmpty()) ONE_SHOT.remove(runKey);
    }

    static void screenTaken() {
        ONE_SHOT.clear();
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

    /** All unique valid email addresses in an iterable of screen texts, preserving order (lowercase deduplicated). */
    static java.util.List<String> findVisibleEmails(Iterable<String> texts) {
        java.util.List<String> out = new java.util.ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (texts == null) return out;
        for (String t : texts) {
            if (t == null || t.isEmpty()) continue;
            Matcher m = EMAIL_PAT.matcher(t);
            while (m.find()) {
                String e = m.group(1);
                String low = e.toLowerCase(Locale.ROOT);
                if (seen.add(low)) out.add(e);
            }
        }
        return out;
    }

    /** Replaces email addresses in text (e.g. so the AI never receives the owner's mail address). */
    static String replaceEmails(String text, String replacement) {
        if (text == null || text.isEmpty()) return text;
        return EMAIL_PAT.matcher(text).replaceAll(Matcher.quoteReplacement(replacement));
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
