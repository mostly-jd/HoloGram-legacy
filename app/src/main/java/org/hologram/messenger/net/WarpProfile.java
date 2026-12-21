package org.hologram.messenger.net;

import android.util.Base64;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** The IPv4 WireGuard profile used by the in-app WARP relay. */
public final class WarpProfile {
    final String privateKey, publicKey, address, dns, host;
    final byte[] presharedKey, reserved;
    final int port, mtu, keepalive;

    private WarpProfile(String privateKey, String publicKey, String address, String dns, String host, int port,
                        int mtu, int keepalive, byte[] presharedKey, byte[] reserved) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
        this.address = address;
        this.dns = dns;
        this.host = host;
        this.port = port;
        this.mtu = mtu;
        this.keepalive = keepalive;
        this.presharedKey = presharedKey;
        this.reserved = reserved;
    }

    public static WarpProfile parse(String source) {
        if (source == null || source.length() > 16384) throw invalid("Use a WireGuard profile smaller than 16 KB.");
        Map<String, String> iface = new HashMap<>(), peer = new HashMap<>();
        Map<String, String> target = null;
        boolean interfaceSeen = false, peerSeen = false;
        for (String line : source.split("\n")) {
            int comment = line.indexOf('#');
            if (comment >= 0) line = line.substring(0, comment);
            line = line.trim();
            if (line.isEmpty() || line.startsWith(";")) continue;
            if ("[Interface]".equalsIgnoreCase(line) && !interfaceSeen && !peerSeen) {
                interfaceSeen = true;
                target = iface;
            } else if ("[Peer]".equalsIgnoreCase(line) && interfaceSeen && !peerSeen) {
                peerSeen = true;
                target = peer;
            } else {
                int equals = line.indexOf('=');
                if (target == null || equals < 1 || line.startsWith("[")) {
                    throw invalid("Import a profile with one [Interface] and one [Peer].");
                }
                String key = line.substring(0, equals).trim().toLowerCase(Locale.US);
                if (target.put(key, line.substring(equals + 1).trim()) != null) {
                    throw invalid("The WireGuard profile contains duplicate settings.");
                }
            }
        }
        String address = firstIpv4(iface.get("address"));
        if (address == null || "0.0.0.0".equals(address)) throw invalid("The profile needs an IPv4 interface address.");
        String dns = firstIpv4(iface.get("dns"));
        String routes = peer.get("allowedips");
        boolean defaultRoute = false;
        if (routes != null) for (String route : routes.split(",")) defaultRoute |= "0.0.0.0/0".equals(route.trim());
        if (!defaultRoute) throw invalid("The peer must allow the IPv4 route 0.0.0.0/0.");
        String endpoint = peer.get("endpoint");
        int colon = endpoint == null ? -1 : endpoint.lastIndexOf(':');
        if (colon < 1) throw invalid("The profile needs an IPv4 endpoint in host:port form.");
        String host = endpoint.substring(0, colon).trim();
        if (!host.matches("[A-Za-z0-9.-]{1,253}")) throw invalid("Use an IPv4 address or hostname for the peer.");
        int port = number(endpoint.substring(colon + 1), 0, 1, 65535, "endpoint port");
        byte[] preshared = peer.containsKey("presharedkey") ? key(peer, "presharedkey") : null;
        byte[] reserved = new byte[3];
        String reservedField = peer.containsKey("reserved") ? peer.get("reserved") : iface.get("reserved");
        if (reservedField != null) {
            String[] values = reservedField.split(",", -1);
            if (values.length != 3) throw invalid("Reserved must contain three comma-separated bytes.");
            for (int i = 0; i < 3; i++) reserved[i] = (byte) number(values[i], 0, 0, 255, "reserved byte");
        }
        return new WarpProfile(Base64.encodeToString(key(iface, "privatekey"), Base64.NO_WRAP),
                Base64.encodeToString(key(peer, "publickey"), Base64.NO_WRAP), address, dns == null ? "1.1.1.1" : dns,
                host, port, number(iface.get("mtu"), 1280, 576, 1420, "MTU"),
                number(peer.get("persistentkeepalive"), 25, 0, 65535, "keepalive"), preshared, reserved);
    }

    private static byte[] key(Map<String, String> section, String name) {
        String value = section.get(name);
        if (value != null && value.matches("[A-Za-z0-9+/]{43}=")) {
            try {
                byte[] key = Base64.decode(value, Base64.NO_WRAP);
                if (key.length == 32) return key;
            } catch (IllegalArgumentException ignored) {}
        }
        throw invalid("The WireGuard profile contains a missing or invalid key.");
    }

    private static String firstIpv4(String list) {
        if (list == null) return null;
        for (String entry : list.split(",")) {
            String[] cidr = entry.trim().split("/", -1);
            if (cidr.length > 2) continue;
            String[] octets = cidr[0].split("\\.", -1);
            if (octets.length != 4) continue;
            StringBuilder ip = new StringBuilder();
            boolean valid = true;
            for (String octet : octets) {
                if (!octet.matches("[0-9]{1,3}") || Integer.parseInt(octet) > 255) { valid = false; break; }
                if (ip.length() > 0) ip.append('.');
                ip.append(Integer.parseInt(octet));
            }
            if (valid) return ip.toString();
        }
        return null;
    }

    private static int number(String text, int fallback, int min, int max, String field) {
        if (text == null) return fallback;
        try {
            int value = Integer.parseInt(text.trim());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {}
        throw invalid("Invalid " + field + " in the WireGuard profile.");
    }

    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(message); }
}
