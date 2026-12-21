package org.hologram.messenger.net;

import org.hologram.messenger.model.ProxyConfig;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/** Routes TDLib through a WireGuard tunnel for an imported WARP profile. */
public final class WarpProvisioner {
    static {
        System.loadLibrary("warp_jni");
    }

    interface Cancellation { boolean cancelled(); }

    private static native String[] nativeStartRelay(String ip, String dns, String endpoint, int port,
                                                   String privateKey, String publicKey, byte[] presharedKey,
                                                   byte[] reserved, int mtu, int keepalive);
    private static native void nativeStopRelay();

    private WarpProvisioner() {}

    static synchronized ProxyConfig start(WarpProfile profile, Cancellation cancellation) throws UnknownHostException {
        for (InetAddress resolved : InetAddress.getAllByName(profile.host)) {
            if (!(resolved instanceof Inet4Address)) continue;
            String ip = resolved.getHostAddress();
            boolean cloudflare = ip.startsWith("162.159.192.") || ip.startsWith("162.159.193.");
            int[] ports = cloudflare && profile.port == 2408 ? new int[]{2408, 500, 1701, 4500} : new int[]{profile.port};
            for (int port : ports) {
                if (cancellation.cancelled()) return null;
                String[] relay = nativeStartRelay(profile.address, profile.dns, ip, port, profile.privateKey,
                        profile.publicKey, profile.presharedKey, profile.reserved, profile.mtu, profile.keepalive);
                if (relay == null) continue;
                ProxyConfig config = new ProxyConfig();
                config.type = ProxyConfig.TYPE_SOCKS5;
                config.server = "127.0.0.1";
                config.port = Integer.parseInt(relay[0]);
                config.username = "hologram";
                config.password = relay[1];
                return config;
            }
            break; // One explicit peer, not a scan or an unverified routing fallback.
        }
        return null;
    }

    static synchronized void stopTunnel() { nativeStopRelay(); }
}
