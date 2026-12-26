package app.maya;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Keeps the first install on the chosen Wi-Fi network until Buddy's installer finishes. */
final class MayaFirstRunDownload implements Account.Listener {
    private static MayaFirstRunDownload active;
    private final ConnectivityManager connectivity;
    private final Account account;

    private MayaFirstRunDownload(ConnectivityManager connectivity, Account account) {
        this.connectivity = connectivity;
        this.account = account;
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
