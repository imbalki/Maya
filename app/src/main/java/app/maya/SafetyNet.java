package app.maya;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The old Buddy checks that still run after Maya's own rules call a step ordinary: the person's
 * always-ask list, Guard.floor (permission / installer / a Settings switch), and built-in risky
 * words. The Smart-mode reviewer and Buddy's longer Hard questions stay out. Tools calls this
 * from tap (element and coordinates), Enter, swipe/scroll (and so do_steps and saved routines).
 * Browser click already used the same ask-list and risky-word test; browser Enter does too.
 * phone_shell always has a command card. Tests run the same methods.
 */
final class SafetyNet {
    private SafetyNet() {
    }

    private static final Pattern DECISION_APP = Pattern.compile("(?i)(permission|installer)");
    private static final Pattern SETTINGS_APP = Pattern.compile("(?i)(settings|security)");

    /** Permission dialogs and installers: every tap is a decision (Allow, Install). */
    static boolean decisionApp(String pkg) {
        return pkg != null && DECISION_APP.matcher(pkg).find();
    }

    /** Settings and security apps: a switch or a row that holds one asks. */
    static boolean settingsApp(String pkg) {
        return pkg != null && SETTINGS_APP.matcher(pkg).find();
    }

    /**
     * Floor from facts the phone walk already has. A permission or installer package always asks.
     * In Settings, a switch or a clickable row that holds one asks; a heading or a plain list row
     * does not.
     */
    static boolean floor(String pkg, boolean checkable, boolean clickableRowHasSwitch, boolean reachedList) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if (decisionApp(pkg)) return true;
        if (!settingsApp(pkg)) return false;
        if (reachedList) return false;
        return checkable || clickableRowHasSwitch;
    }

    /**
     * After Maya called the step ordinary (OTHER or NAV): always-ask, then Guard.floor, and only
     * then the never-ask list, which skips nothing but the built-in risky words. An already-approved
     * card is not asked twice. Tools and BrowserTools both call this.
     */
    static boolean stillAsk(boolean alreadyApproved, boolean userAsks, boolean floorTarget, boolean floorHit,
                            boolean builtin, boolean riskyTarget, boolean riskyHit) {
        return stillAsk(alreadyApproved, userAsks, floorTarget, floorHit, builtin, riskyTarget, riskyHit, false);
    }

    static boolean stillAsk(boolean alreadyApproved, boolean userAsks, boolean floorTarget, boolean floorHit,
                            boolean builtin, boolean riskyTarget, boolean riskyHit, boolean allowListed) {
        if (alreadyApproved) return false;
        if (userAsks || floorTarget || floorHit) return true;
        if (allowListed) return false;
        return builtin && (riskyTarget || riskyHit);
    }

    /**
     * A chat's run rule may cover an ordinary send. It must not skip a card for a delete, a public
     * post, a payment, an unseen surface, a command, a permission, an install, a Settings switch,
     * or a button on the person's always-ask list.
     * S8 must bind an approval to the exact action, app, receiver and text.
     */
    static boolean ruleMaySkip(MayaCards.Action action, boolean userAsks, boolean floor) {
        if (userAsks || floor) return false;
        if (action == MayaCards.Action.DELETE || action == MayaCards.Action.PUBLIC_POST
                || action == MayaCards.Action.PAYMENT || action == MayaCards.Action.UNSEEN
                || action == MayaCards.Action.COMMAND) {
            return false;
        }
        return true;
    }

    // A stored confirm never covers a later tap, send, reply or link. S8 must bind an approval to
    // the exact action, app, receiver and text.

    private static final String[] AD_VIDEO_HOSTS = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
            "2mdn.net", "adnxs.com", "adsrvr.org", "advertising.com", "criteo.com", "taboola.com",
            "outbrain.com", "youtube.com", "youtube-nocookie.com", "youtu.be", "vimeo.com",
            "dailymotion.com"
    };

    /**
     * Advert and video frames: known hosts (and their subdomains), or whole words in id, class,
     * title and address path. Split at non-letters and camelCase. A payment, checkout, order or
     * total word means it is never an advert. Same rules as browser.js isAdOrVideo.
     */
    static boolean isAdOrVideo(String address, String id, String className, String title) {
        String path = addressPath(address);
        if (payCheckoutOrderTotal(id) || payCheckoutOrderTotal(className) || payCheckoutOrderTotal(title)
                || payCheckoutOrderTotal(path) || payCheckoutOrderTotal(address)) {
            return false;
        }
        if (adOrVideoHost(addressHost(address))) return true;
        return adOrVideoToken(id) || adOrVideoToken(className) || adOrVideoToken(title) || adOrVideoToken(path);
    }

    static boolean adOrVideoHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("www.")) h = h.substring(4);
        if (googleAdServiceHost(h)) return true;
        for (int i = 0; i < AD_VIDEO_HOSTS.length; i++) {
            String n = AD_VIDEO_HOSTS[i];
            if (h.equals(n) || h.endsWith("." + n)) return true;
        }
        return false;
    }

    /**
     * Exact adservice.google host, or a true subdomain of one, with a real Google country ending:
     * com, two letters, co.xx or com.xx. Lookalikes such as adservice.google.evil.example are not.
     */
    static boolean googleAdServiceHost(String host) {
        if (host == null || host.isEmpty()) return false;
        return host.matches("(?:.+\\.)?adservice\\.google\\.(?:com|[a-z]{2}|co\\.[a-z]{2}|com\\.[a-z]{2})");
    }

    static boolean adOrVideoToken(String s) {
        String[] parts = wholeWords(s);
        for (int i = 0; i < parts.length; i++) {
            String t = parts[i];
            if (t.equals("ad") || t.equals("ads") || t.equals("advert") || t.equals("advertisement")
                    || t.equals("video") || t.equals("player")) {
                return true;
            }
        }
        return false;
    }

    static boolean payCheckoutOrderTotal(String s) {
        String[] parts = wholeWords(s);
        for (int i = 0; i < parts.length; i++) {
            String t = parts[i];
            if (t.equals("payment") || t.equals("checkout") || t.equals("order") || t.equals("total")
                    || t.equals("pay")) {
                return true;
            }
        }
        return false;
    }

    /** Split at anything that is not a letter, and at camelCase. */
    static String[] wholeWords(String s) {
        if (s == null || s.isEmpty()) return new String[0];
        String camel = s.replaceAll("([a-z])([A-Z])", "$1 $2");
        return camel.toLowerCase(Locale.ROOT).split("[^a-z]+");
    }

    static String addressHost(String address) {
        if (address == null || address.isEmpty()) return "";
        try {
            String h = new java.net.URI(address).getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }

    static String addressPath(String address) {
        if (address == null || address.isEmpty()) return "";
        try {
            String p = new java.net.URI(address).getPath();
            return p == null ? "" : p;
        } catch (Exception e) {
            int slash = address.indexOf('/');
            return slash >= 0 ? address.substring(slash) : address;
        }
    }

    /** Ordinary web click: always-ask, then never-ask (which skips only built-in risky words). */
    static boolean browserOrdinaryAsk(boolean allowListed, boolean askListed, boolean builtin, boolean risky) {
        return stillAsk(false, askListed, false, false, builtin, risky, false, allowListed);
    }

    /**
     * One source for a web message card, the bound copy, and the check before the press or Enter:
     * the composer that belongs to the control, its receivers, and for mail the subject AND the body.
     * The focused field counts only when it is that composer. A search field is never the draft.
     */
    static final class WebDraft {
        static final String CANNOT_TELL = "Maya cannot tell what will be sent.";
        static final String CANNOT_READ = "Maya cannot read the message that would be sent.";
        static final WebDraft NONE = pick(0, "", false, false, "", "", "", "", false);

        final String quote;
        final String to;
        final boolean unknown, unread, mail, search, focusedIsComposer, focusedMultiline, focusedMailField;

        WebDraft(String quote, String to, boolean unknown, boolean unread, boolean mail, boolean search) {
            this(quote, to, unknown, unread, mail, search, false, false, false);
        }

        WebDraft(String quote, String to, boolean unknown, boolean unread, boolean mail, boolean search,
                 boolean focusedIsComposer) {
            this(quote, to, unknown, unread, mail, search, focusedIsComposer, false, false);
        }

        WebDraft(String quote, String to, boolean unknown, boolean unread, boolean mail, boolean search,
                 boolean focusedIsComposer, boolean focusedMultiline, boolean focusedMailField) {
            this.quote = quote == null ? "" : quote;
            this.to = to == null ? "" : to;
            this.unknown = unknown;
            this.unread = unread;
            this.mail = mail;
            this.search = search;
            this.focusedIsComposer = focusedIsComposer;
            this.focusedMultiline = focusedMultiline;
            this.focusedMailField = focusedMailField;
        }

        /** True when this is a message Maya must show a card for. */
        boolean countsAsTyped() {
            return unknown || unread || (!quote.isEmpty() && !unknown && !unread);
        }

        /** Text quoted on the card. Empty when the card is the cannot-tell / cannot-read sentence. */
        String quotedOnCard() {
            return unknown || unread ? "" : quote;
        }

        /** Bound copy and the reread check: the status sentence or the composer text, never a guess. */
        String boundText() {
            return quote;
        }

        /** Card body when Maya cannot name the draft; null means use the usual chat line. */
        String cardSentence() {
            if (unknown) return CANNOT_TELL;
            if (unread) return CANNOT_READ;
            return null;
        }

        /**
         * Enter is a message only when the focused field is the composer (or one of the equal ones).
         * Search is never a message. Mail Enter adds a line only in a textarea, an editable area,
         * or a receiver/subject field. A one-line message box still asks, even with an e-mail
         * field elsewhere on the page.
         */
        boolean enterIsMessage() {
            if (search || !countsAsTyped()) return false;
            if (mail && (focusedMultiline || focusedMailField)) return false;
            return focusedIsComposer;
        }

        static WebDraft pick(int composerCount, String composerText, boolean focusedIsComposer,
                             boolean focusedIsSearch, String focusedText, String to,
                             String subject, String body, boolean mail) {
            return pick(composerCount, composerText, focusedIsComposer, focusedIsSearch, focusedText,
                    to, subject, body, mail, false, false);
        }

        static WebDraft pick(int composerCount, String composerText, boolean focusedIsComposer,
                             boolean focusedIsSearch, String focusedText, String to,
                             String subject, String body, boolean mail,
                             boolean focusedMultiline, boolean focusedMailField) {
            String rec = nz(to);
            boolean isMail = mail || !nz(subject).isEmpty();
            // A search field is never the draft. Once a composer belongs to the control, this is a
            // message even if a search box is focused.
            boolean search = focusedIsSearch && composerCount == 0 && !isMail;
            if (composerCount > 1) {
                return new WebDraft(CANNOT_TELL, rec, true, false, isMail, false, focusedIsComposer,
                        focusedMultiline, focusedMailField);
            }
            String text;
            if (isMail) {
                text = mailText(subject, body);
                if (text.isEmpty()) text = nz(composerText);
            } else if (composerCount == 1) {
                if (focusedIsComposer && !focusedIsSearch && !nz(focusedText).isEmpty()) {
                    text = nz(focusedText);
                } else {
                    text = nz(composerText);
                }
            } else {
                return new WebDraft("", rec, false, false, isMail, search, focusedIsComposer,
                        focusedMultiline, focusedMailField);
            }
            if (text.isEmpty()) {
                return new WebDraft(CANNOT_READ, rec, false, true, isMail, false, focusedIsComposer,
                        focusedMultiline, focusedMailField);
            }
            return new WebDraft(text, rec, false, false, isMail, false, focusedIsComposer,
                    focusedMultiline, focusedMailField);
        }

        static String mailText(String subject, String body) {
            String s = nz(subject), b = nz(body);
            if (s.isEmpty()) return b;
            if (b.isEmpty()) return s;
            return s + "\n" + b;
        }

        private static String nz(String s) {
            return s == null ? "" : s.trim();
        }
    }

    /**
     * A web button that doesn't say what it does may send any words on the page. The page's one filled box is the
     * draft; with several, the box that looks like its own may not be the one it sends: {@link WebDraft#CANNOT_TELL}.
     */
    static WebDraft namelessDraft(WebDraft own, boolean nameless, int unsent, String unsentText) {
        if (!nameless || unsent <= 0) return own;
        return WebDraft.pick(unsent, unsent == 1 ? unsentText : "", false, false, "", "", "", "", false);
    }

    /**
     * Phone one-shot card, bound copy and Enter check: the composer the walk decided on
     * (named or inferred), not the focused field.
     */
    static WebDraft phoneComposer(ScreenDecision.Screen scr) {
        if (scr == null || !scr.composerDecided) return WebDraft.NONE;
        if (scr.composerUnknown) {
            return new WebDraft(WebDraft.CANNOT_TELL, "", true, false, false, false);
        }
        if (scr.composerUnreadable) {
            return new WebDraft(WebDraft.CANNOT_READ, "", false, true, false, false);
        }
        return WebDraft.pick(1, scr.composerText, false, false, "", "", "", "", false);
    }

    /**
     * Text for a public-post or message card: the composer the walk decided on, else the focused
     * field's words, only when that field is proven to be the composer: the box the walk chose but
     * could not read (same bounds, or the same node), or, when the walk chose none, the only box
     * to write in on a screen read to the end ({@link ScreenWalk#onlyWritingBox}). A focused search, address, To or Subject box never appears as
     * the post or message. Several boxes: {@link WebDraft#CANNOT_TELL}. Nothing readable:
     * {@link WebDraft#CANNOT_READ}. Never a guess.
     */
    static String cardDraft(ScreenDecision.Screen scr, String focused) {
        return cardDraft(scr, focused, false, "");
    }

    static String cardDraft(ScreenDecision.Screen scr, String focused, boolean focusedIsComposer) {
        return cardDraft(scr, focused, focusedIsComposer, "");
    }

    static String cardDraft(ScreenDecision.Screen scr, String focused, boolean focusedIsComposer,
                            String focusedKind) {
        WebDraft phone = phoneComposer(scr);
        if (phone.unknown) return WebDraft.CANNOT_TELL;
        if (phone.countsAsTyped() && !phone.unread) return phone.quotedOnCard();
        if (!focusedIsComposer || neverPostField(focusedKind)) return WebDraft.CANNOT_READ;
        String t = focused == null ? "" : focused.trim();
        return t.isEmpty() ? WebDraft.CANNOT_READ : t;
    }

    /**
     * The words on the card of a phone button that doesn't say what it does. filled: the boxes it could send
     * ({@link ScreenWalk#filledBoxes}), null when not all could be read. The composer is quoted only when it is the
     * one filled box; otherwise another box may be what goes: {@link WebDraft#CANNOT_TELL}.
     */
    static String unclearDraft(String composer, List<String> filled) {
        if (filled == null || filled.size() > 1) return WebDraft.CANNOT_TELL;
        // (nothing filled any more: the words read a moment ago are old)
        if (filled.isEmpty() || composer == null || WebDraft.CANNOT_READ.equals(composer)) return WebDraft.CANNOT_READ;
        return squash(composer).equals(squash(filled.get(0))) ? composer : WebDraft.CANNOT_TELL;
    }

    /** What a card says of words it can't show when the button may send nothing at all. Other words stay as they are. */
    static String unclearStatus(String draft) {
        if (WebDraft.CANNOT_READ.equals(draft)) return "If it sends something, Maya cannot show the words.";
        if (WebDraft.CANNOT_TELL.equals(draft)) return "If it sends something, Maya cannot tell what.";
        return draft;
    }

    private static String squash(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }

    /**
     * True when the focused field is the composer the walk chose: the same node, or the same
     * window and the same bounds.
     */
    static boolean focusedIsComposer(ScreenDecision.Screen scr, int l, int t, int r, int b,
                                     boolean sameNode) {
        if (sameNode) return true;
        if (scr == null || !scr.composerDecided) return false;
        if (scr.composerL == 0 && scr.composerT == 0 && scr.composerR == 0 && scr.composerB == 0) {
            return false;
        }
        return scr.composerL == l && scr.composerT == t && scr.composerR == r && scr.composerB == b;
    }

    static boolean neverPostField(String kind) {
        if (kind == null) return false;
        String k = kind.trim().toLowerCase(Locale.ROOT);
        return k.equals("search") || k.equals("recipient") || k.equals("subject")
                || k.equals("address") || k.equals("to") || k.equals("amount") || k.equals("password");
    }

    /**
     * Could Enter in this filled box send or post what was typed? Anything whose own name doesn't say it is
     * something else (search, address, subject, To, amount, secret) might be a chat box, so Enter there asks.
     * What was typed never makes it safe: "1234" in a chat box is still a message.
     */
    static boolean enterMayPost(String typed, String desc, String viewId, String hint, String inputType) {
        if (typed == null || typed.trim().isEmpty()) return false;
        String in = inputType == null ? "" : inputType.trim().toLowerCase(Locale.ROOT);
        if (in.equals("email") || in.equals("uri") || in.equals("datetime")) return false;
        if (in.equals("password") || in.equals("pin") || ScreenDecision.isNumericType(in) || in.equals("phone")) return false;
        String kind = postFieldKind(desc, viewId, hint, inputType);
        if (kind.equals("search")) return false;
        String name = ((desc == null ? "" : desc) + " " + (hint == null ? "" : hint)).trim();
        if (ScreenDecision.namedMessage(viewId, name)) return true; // "Message about your card" too
        // "Ask about your card" may be a chat: it asks, and the card doesn't show the words ({@link #secretBox})
        if (kind.equals("password")) return true;
        // "To", "Subject" or "Address" name the box; a sentence such as "Write to Asha" doesn't
        return !neverPostField(kind) || name.split("\\s+").length > 2;
    }

    private static final Pattern CHROMIUM = Pattern.compile("com\\.android\\.chrome|com\\.chrome\\.(?:beta|dev|canary)|"
            + "com\\.brave\\.browser|com\\.microsoft\\.emmx|com\\.vivaldi\\.browser");

    /** The address bar of a browser Maya knows, by that app's own full id. A box in a web page can't be one. */
    static boolean addressBar(String pkg, String viewId) {
        if (pkg == null || viewId == null) return false;
        String bar = CHROMIUM.matcher(pkg).matches() ? "url_bar"
                : pkg.equals("com.sec.android.app.sbrowser") ? "location_bar_edit_text"
                : pkg.equals("org.mozilla.firefox") ? "mozac_browser_toolbar_edit_url_view"
                : pkg.equals("com.opera.browser") ? "url_field"
                : pkg.equals("com.duckduckgo.mobile.android") ? "omnibarTextInput" : null;
        return bar != null && viewId.equals(pkg + ":id/" + bar);
    }

    private static final String HOST = "(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)+[a-z0-9-]*[a-z0-9]";
    /** http or https with a plain host; or a bare host, where no colon may follow. */
    private static final Pattern PLAIN_ADDRESS = Pattern.compile("(?i)https?://" + HOST + "(?::\\d{1,5})?(?:[/?#][^\\s\\\\]*)?|"
            + HOST + "(?:/[^\\s\\\\:]*)?");
    /** Search words: letters or digits first, and nothing in them that could make an address of another kind. */
    private static final Pattern PLAIN_SEARCH = Pattern.compile("[\\p{L}\\p{N}\"'\u201c][^:\uff1a\ufe55\ufe13\u2236\ua789\\\\/<>\\{\\}\\p{Cc}\\p{Cf}]*");

    /**
     * Enter here only opens a page or looks something up: a known browser's own address bar (appOwn: outside any web
     * page) with text that is known to be plain: a web address, a bare host name, or search words. All else asks as before.
     */
    static boolean addressEnter(String pkg, String viewId, String typed, boolean appOwn) {
        if (!appOwn || typed == null || !addressBar(pkg, viewId)) return false;
        String t = typed.trim();
        if (t.length() > 2000 || t.toLowerCase(Locale.ROOT).contains("%3a") && !t.regionMatches(true, 0, "http", 0, 4)) return false;
        return PLAIN_ADDRESS.matcher(t).matches() || PLAIN_SEARCH.matcher(t).matches();
    }

    private static final Pattern BROWSER_NAV_ID = Pattern.compile("home_button|tab_switcher_button|refresh_button|"
            + "back_button|forward_button");

    /**
     * A known browser's own home, tabs, reload, back or forward button, by that app's own full id: it moves between
     * pages, it sends nothing. Never by its words, and never in a web page (appOwn: outside any).
     */
    static boolean browserButton(String pkg, String viewId, boolean appOwn) {
        if (!appOwn || pkg == null || viewId == null || !CHROMIUM.matcher(pkg).matches()) return false;
        String own = pkg + ":id/";
        return viewId.startsWith(own) && BROWSER_NAV_ID.matcher(viewId.substring(own.length())).matches();
    }

    /**
     * Could a button that doesn't say what it does send what is in this filled box? Unlike Enter, a button sends the
     * whole form: a subject, a receiver, a link, a number or a code counts too. Only a search box, a date and a known
     * browser's own address bar don't.
     */
    static boolean pressMaySend(String typed, String desc, String viewId, String hint, String inputType, String pkg,
                                boolean inWebPage) {
        if (typed == null || typed.trim().isEmpty()) return false;
        if (!inWebPage && addressBar(pkg, viewId)) return false;
        String in = inputType == null ? "" : inputType.trim().toLowerCase(Locale.ROOT);
        // ("Search access code" takes a code, not a search: it counts, and its words stay hidden)
        if (secretBox(desc, viewId, hint, inputType)) return true;
        if (in.equals("datetime") || onlyItsLabel(typed, desc, hint)) return false;
        if (ScreenDecision.namedMessage(viewId, (desc == null ? "" : desc) + " " + (hint == null ? "" : hint))) return true;
        if (!postFieldKind(desc, viewId, hint, inputType).equals("search")) return true;
        // ("Job search goals" only mentions a search: it is a box to write in)
        String id = viewId == null ? "" : viewId.substring(viewId.lastIndexOf('/') + 1);
        return !in.equals("search") && !searchBoxName(id, desc, hint);
    }

    private static final Pattern BOX_LABEL = Pattern.compile("(?iu)(?:.*[^\\p{L}\\p{M}])?(?:input|text|edit|entry)\\s*(?:field|box|area)");

    /**
     * An empty box that gives its own name as its words ("Amount input field"): they are its description or hint too,
     * and name a box. Not by being the same alone: some apps repeat what was typed in the description.
     */
    private static boolean onlyItsLabel(String typed, String desc, String hint) {
        String t = typed.trim();
        return (t.equals(desc == null ? "" : desc.trim()) || t.equals(hint == null ? "" : hint.trim())) && BOX_LABEL.matcher(t).matches();
    }

    /**
     * Words in a box that the button beside it could send: not what stands in a search box, an address bar or a box that
     * only shows its label ({@link #pressMaySend}). In a web page, which names its boxes itself, and in a messaging app
     * every filled box counts.
     */
    static boolean writtenWords(String typed, String desc, String viewId, String hint, String inputType, String pkg, boolean inWebPage) {
        if (typed == null || typed.trim().isEmpty()) return false;
        if (inWebPage) return true;
        return !addressBar(pkg, viewId) && (SendRules.messaging(pkg) || pressMaySend(typed, desc, viewId, hint, inputType, pkg, false));
    }

    /** "Search", "Search jobs", "site_search_input": the name of a box that searches. As isSearchName in browser.js. */
    private static final Pattern SEARCH_BOX = Pattern.compile("(?iu)^(?:(?:google(?:\\s?app)?|gh|rs|site|web|header|nav|top|main|"
            + "global|mobile|desktop|page|app|home|toolbar|menu|action|open|edit|et|input|txt|text|field|form|product|quick|my|the)\\s+)*"
            + "search(?:$|\\s*(?:box|bar|field|input|term|text|query|view)s?(?![\\p{L}\\p{M}])|"
            + "[^\\p{L}](?!\\s*(?:goals?|history|experiences?|strategy|plans?|notes?|criteria|preferences?|reasons?|"
            + "summary|status|details|description|progress|results?|requirements?)(?![\\p{L}\\p{M}])))");

    private static boolean searchBoxName(String id, String... seen) {
        boolean found = SEARCH_BOX.matcher(nameWords(id).trim()).find();
        for (String s : seen) {
            String w = nameWords(s).trim();
            if (SEARCH_BOX.matcher(w).find()) found = true;
            else if (SEARCH_NAME.matcher(w.toLowerCase(Locale.ROOT)).find()) return false;
        }
        return found;
    }

    /**
     * What kind of box this is, from its own name (id, hint, description) and input type. Never from what was
     * typed in it: a post about "my new address" is still a post.
     */
    private static final Pattern CODE_BOX = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:code|card\\s*holder|mm\\s*[/.\\-–]?\\s*yy(?:yy)?|कोड|குறியீடு"
            + "|pass\\s*(?:code|word|phrase)s?|[mt]\\s*pin|vpa|(?:virtual\\s*)?payment\\s*address)(?![\\p{L}\\p{M}])");

    private static final Pattern SEARCH_NAME = Pattern.compile("(?<!re)search"); // a "Research title" isn't one

    /** A name's words: camel case (PINCode too), "_" and "-" are word breaks. */
    private static String nameWords(String s) {
        return s == null ? "" : s.replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replaceAll("([A-Z])([A-Z][a-z])", "$1 $2").replace('_', ' ').replace('-', ' ');
    }

    static String postFieldKind(String desc, String viewId, String hint, String inputType) {
        String blob = ((desc == null ? "" : desc) + " " + (viewId == null ? "" : viewId)
                + " " + (hint == null ? "" : hint)).toLowerCase(Locale.ROOT);
        String in = inputType == null ? "" : inputType.trim().toLowerCase(Locale.ROOT);
        if (ScreenDecision.secretField(new ScreenDecision.Control("", viewId, "edit", false, false, false, true,
                hint, desc, "", in, false, ""))) return "password";
        if (in.equals("search") || SEARCH_NAME.matcher(blob).find()) return "search";
        if (in.equals("address") || blob.contains("address")) return "address";
        // a box for "the code" may take a one-time or secret code, letters and all: never quoted
        if (secretNamed(desc, viewId, hint, in)) return "password";
        return ScreenDecision.editKind("", viewId, hint, inputType, desc);
    }

    private static boolean secretNamed(String desc, String viewId, String hint, String in) {
        String id = nameWords(viewId == null ? "" : viewId.substring(viewId.lastIndexOf('/') + 1));
        String d = nameWords(desc), h = nameWords(hint);
        return ScreenDecision.secretField(new ScreenDecision.Control("", id, "edit", false, false, false, true,
                h, d, "", in, false, "")) || CODE_BOX.matcher(d + " " + id + " " + h).find();
    }

    /**
     * The box is, or may be, for a password, PIN, OTP, card or code: what is in it is never shown on a card. Asked
     * before anything else: a code box with "address" or "search" in its name is still secret.
     */
    static boolean secretBox(String desc, String viewId, String hint, String inputType) {
        String in = inputType == null ? "" : inputType.trim().toLowerCase(Locale.ROOT);
        return "password".equals(postFieldKind(desc, viewId, hint, inputType)) || secretNamed(desc, viewId, hint, in);
    }

    /** Card line for {@link #cardDraft}: the words, or the cannot-read / cannot-tell sentence unquoted. */
    static String cardDraftLine(String draft) {
        if (draft == null || draft.trim().isEmpty()) return WebDraft.CANNOT_READ;
        String t = draft.trim();
        if (WebDraft.CANNOT_READ.equals(t) || WebDraft.CANNOT_TELL.equals(t)) return t;
        return "\u201c" + t + "\u201d";
    }

    /**
     * The card for Enter on a web page. typed is {@link #enterIsMessage}: it is already false where Enter in a
     * mail only adds a line, so a mail field on the page never silences Enter in a one-line message box.
     */
    static ChatAsk webEnterAsk(boolean search, boolean mail, boolean sendLike, boolean typed) {
        return chatAsk(false, search, mail, mail && !typed, sendLike, true, false, typed);
    }

    /** Enter is a message only when the focused field is the composer (or one of the equal ones). */
    static boolean enterIsMessage(WebDraft web) {
        return web != null && web.enterIsMessage();
    }


    static boolean mayaApp(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim().toLowerCase(Locale.ROOT);
        return p.equals("app.maya") || p.startsWith("app.maya.");
    }

    /**
     * A message to a person asks. Search boxes and Maya's own app are not messages.
     * SMS, WhatsApp and mail keep the contact card (Always). Every other app's Send,
     * or Enter that sends, beside typed text uses a one-shot card (text and receiver,
     * no Always), whether or not the app is on Buddy's chat list.
     */
    enum ChatAsk { NONE, CONTACT, ONCE }

    static boolean contactChannel(SendRules.Channel ch) {
        return ch == SendRules.Channel.SMS || ch == SendRules.Channel.WHATSAPP || ch == SendRules.Channel.MAIL;
    }

    /** Always is only for the contact card, never for a one-shot chat card. */
    static boolean allowsAlways(ChatAsk ask) {
        return ask == ChatAsk.CONTACT;
    }

    /**
     * @param mayaApp Maya itself (never a message to a person)
     * @param search a search box (Enter searches; Send beside search is not a message)
     * @param contactChannel SMS, WhatsApp or mail
     * @param mail mail specifically: Enter adds a line, it does not send
     * @param sendLike the control is Send (label, Enter, or a send id)
     * @param enter IME Enter
     * @param besideFilled Send sits beside a filled message box
     * @param typedComposer a named or inferred message box holds typed text
     */
    static ChatAsk chatAsk(boolean mayaApp, boolean search, boolean contactChannel, boolean mail,
                           boolean sendLike, boolean enter, boolean besideFilled, boolean typedComposer) {
        if (mayaApp || search) return ChatAsk.NONE;
        boolean sending;
        if (enter) {
            if (mail) return ChatAsk.NONE;
            if (contactChannel) sending = true;
            else sending = typedComposer;
        } else {
            sending = sendLike && (besideFilled || typedComposer);
        }
        if (!sending) return ChatAsk.NONE;
        return contactChannel ? ChatAsk.CONTACT : ChatAsk.ONCE;
    }
}
