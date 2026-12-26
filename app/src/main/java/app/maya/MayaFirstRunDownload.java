package app.maya;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Keeps the first install on the chosen Wi-Fi network until Buddy's installer finishes. */
final class MayaFirstRunDownload implements Account.Listener {
    static final String PREFS = "maya";
    static final String STARTED_FREE_KEY = "maya_first_started_free";
    static final String MOBILE_DATA_KEY = "maya_first_mobile_data";

    private static MayaFirstRunDownload active;
    private final ConnectivityManager connectivity;
    private final Account account;

    private MayaFirstRunDownload(ConnectivityManager connectivity, Account account) {
        this.connectivity = connectivity;
        this.account = account;
    }

    /** True while the active network is Wi-Fi or Ethernet. */
    static boolean wifi(Context context) {
        if (context == null) return false;
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    }

    /**
     * Starts or resumes the opencode install when the person tapped Start free earlier, it is still missing,
     * and the chosen network allows it. Works during first run, after onboarding, and after an app restart.
     */
    static boolean maybeResume(Context context, boolean mobileDataAllowed) {
        if (context == null) return false;
        if (context instanceof Activity && ((Activity) context).isFinishing()) return false;
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean startedFree = p.getBoolean(STARTED_FREE_KEY, false);
        Account a = Account.of("opencode");
        boolean installed = SetupState.installed(context, "opencode");
        if (!MayaFirstRunLogic.mayAutoInstall(startedFree, installed, a.busy(),
                a.step == Account.Step.ERROR, wifi(context), mobileDataAllowed)) return false;
        return start(context, a, mobileDataAllowed);
    }

    static synchronized boolean start(Context context, Account account, boolean mobileDataAllowed) {
        if (active != null) return false;
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        if (mobileDataAllowed) return account.install(context);
        Network wifi = cm.getActiveNetwork();
        NetworkCapabilities caps = cm.getNetworkCapabilities(wifi);
        if (caps == null || !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return false;
        if (!cm.bindProcessToNetwork(wifi)) return false;
        MayaFirstRunDownload guard = new MayaFirstRunDownload(cm, account);
        active = guard;
        Account.addListener(guard);
        if (account.install(context)) return true;
        guard.release();
        return false;
    }

    @Override public void onAccountChanged() {
        if (!account.busy()) release();
    }

    private synchronized void release() {
        if (active != this) return;
        Account.removeListener(this);
        connectivity.bindProcessToNetwork(null);
        active = null;
    }
}
