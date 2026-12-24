package android.net;

/** The calls the shared network checks make. See android.content.Context. */
public final class ConnectivityManager {
    private ConnectivityManager() {}

    public Network getActiveNetwork() { return null; }

    public NetworkCapabilities getNetworkCapabilities(Network network) { return null; }

    public Network[] getAllNetworks() { return new Network[0]; }
}
