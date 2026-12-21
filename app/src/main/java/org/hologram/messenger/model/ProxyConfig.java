package org.hologram.messenger.model;

public class ProxyConfig {
    public static final int TYPE_SOCKS5 = 1;
    public static final int TYPE_MTPROTO = 2;

    public int tdlibProxyId;
    public int type;
    public String server;
    public int port;
    public String username;
    public String password;
    public String secret;
    public boolean isEnabled;
    public long pingMs = -1;

    public boolean isValid() {
        if (server == null || !server.matches("[a-zA-Z0-9.:_-]{1,253}") || port < 1 || port > 65535) return false;
        if (type == TYPE_MTPROTO) return secret != null && secret.matches("[A-Za-z0-9_+/=-]{16,512}");
        return type == TYPE_SOCKS5;
    }

    public String getDisplayLabel() {
        String proto = (type == TYPE_MTPROTO) ? "MTProto" : "SOCKS5";
        return proto + " • " + server + ":" + port;
    }
}
