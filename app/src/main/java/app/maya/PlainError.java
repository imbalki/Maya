package app.maya;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns an agent's raw error text into what the chat is allowed to show: a plain sentence, never terminal colours,
 * commands, paths or code. The raw text stays in the run's private error log and in {@code runErrors} (Auto and
 * FreeModels read it for limits and sign-in problems, unchanged). A cancelled or refused tool is not a failed answer.
 * Pure Java (JVM-tested in PlainErrorTest).
 */
final class PlainError {
    private PlainError() {
    }

    enum Kind {
        /** A tool call (web search, shell, file edit) was cancelled or refused, not the model's answer. */
        TOOL_REFUSED,
        NO_INTERNET,
        SIGN_IN,
        LIMIT,
        GENERIC
    }

    /** ANSI terminal colour/control sequences, as engines print them (for example ESC[93m). */
    private static final Pattern ANSI = Pattern.compile(
            "\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007]*(?:\\u0007|\\u001B\\\\)|[@-_])");
    private static final Pattern CONTROL = Pattern.compile("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]");

    /** The text with terminal colours and control codes taken out. */
    static String stripAnsi(String text) {
        if (text == null) return "";
        String s = ANSI.matcher(text).replaceAll("");
        return CONTROL.matcher(s).replaceAll("");
    }

    /**
     * True when an error event carries an engine's raw text: a result event with is_error (every agent), or a
     * maya_error marked raw by the helper. Every other maya_error is Maya's own sentence, shown word for word.
     */
    static boolean isRawError(String type, boolean isError, boolean raw) {
        if ("result".equals(type)) return isError;
        return "maya_error".equals(type) && raw;
    }

    static Kind kind(String raw) {
        String low = stripAnsi(raw).toLowerCase(Locale.ROOT);
        if (low.trim().isEmpty()) return Kind.GENERIC;
        if (refusalText(low)) return Kind.TOOL_REFUSED;
        if (isNoInternet(low)) return Kind.NO_INTERNET;
        if (isSignIn(low)) return Kind.SIGN_IN;
        if (isLimit(low)) return Kind.LIMIT;
        return Kind.GENERIC;
    }

    static boolean isToolRefusal(String raw) {
        return refusalText(stripAnsi(raw).toLowerCase(Locale.ROOT));
    }

    private static boolean refusalText(String low) {
        if (low.contains("cancelled a request for input") || low.contains("canceled a request for input")
                || low.contains("request for input this run cannot answer")) return true;
        if (low.contains("permission") && (low.contains("denied") || low.contains("rejected")
                || low.contains("refused") || low.contains("cancel") || low.contains("not granted"))) return true;
        if (low.contains("rejected") && (low.contains("permission") || low.contains("tool") || low.contains("user")
                || low.contains("approval") || low.contains("request"))) return true;
        if (low.contains("denied") && (low.contains("permission") || low.contains("access") || low.contains("tool")
                || low.contains("user") || low.contains("approval"))) return true;
        if (low.contains("tool") && (low.contains("cancel") || low.contains("aborted") || low.contains("refused")
                || low.contains("not allowed") || low.contains("not permitted") || low.contains("disabled"))) return true;
        return low.contains("not allowed to use") || low.contains("not allowed to run")
                || low.contains("operation was cancelled") || low.contains("operation was canceled")
                || low.contains("cancelled by user") || low.contains("canceled by user")
                || low.contains("was not run") || low.contains("request was cancelled")
                || low.contains("request was canceled") || low.contains("user refused");
    }

    private static boolean isNoInternet(String low) {
        if (low.contains("127.0.0.1") || low.contains("localhost")) return false;
        return low.contains("no internet") || low.contains("no network")
                || low.contains("network is unreachable") || low.contains("host is unreachable")
                || low.contains("enotfound") || low.contains("eai_again") || low.contains("enetunreach")
                || low.contains("ehostunreach") || low.contains("could not resolve host")
                || low.contains("failed to resolve") || low.contains("unable to resolve host")
                || low.contains("unknownhostexception") || low.contains("you are offline")
                || low.contains("device is offline") || low.contains("network error")
                || low.contains("networkerror") || low.contains("no connection")
                || low.contains("connection timed out") || low.contains("connection refused")
                || low.contains("failed to connect") || low.contains("couldn't connect")
                || low.contains("could not connect") || low.contains("network request failed")
                || low.contains("check your internet") || low.contains("offline");
    }

    private static boolean isSignIn(String low) {
        return low.contains("unauthorized") || low.contains("401") || low.contains("403 forbidden")
                || low.contains("invalid api key") || low.contains("incorrect api key")
                || low.contains("api key not valid") || low.contains("invalid x-api-key")
                || low.contains("authentication failed") || low.contains("authentication error")
                || low.contains("failed to authenticate") || low.contains("not signed in")
                || low.contains("not logged in") || low.contains("please sign in")
                || low.contains("please log in") || low.contains("login required")
                || low.contains("sign in to") || low.contains("sign-in required")
                || low.contains("re-authenticate") || low.contains("token expired")
                || low.contains("invalid token") || low.contains("invalid_grant")
                || low.contains("no credentials") || low.contains("missing api key")
                || low.contains("api key is invalid") || low.contains("invalid key")
                || (low.contains("api key") && (low.contains("rejected") || low.contains("expired")
                        || low.contains("missing")));
    }

    private static boolean isLimit(String low) {
        return low.contains("rate limit") || low.contains("rate_limit") || low.contains("ratelimit")
                || low.contains("too many requests") || low.contains("429") || low.contains("quota")
                || low.contains("usage limit") || low.contains("limit exceeded") || low.contains("limit reached")
                || low.contains("used up") || low.contains("out of credits") || low.contains("insufficient credit")
                || low.contains("credit balance") || low.contains("payment required") || low.contains("402")
                || low.contains("503") || low.contains("free tier") || low.contains("overloaded") || low.contains("is busy");
    }
}
