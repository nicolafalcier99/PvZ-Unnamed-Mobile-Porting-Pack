package io.github.wszqkzqk.pvzportable;

// PVZU: the address the Wi-Fi drop shows: the first private (site-local) IPv4 of an up, non-loopback interface,
// Wi-Fi or the phone's own hotspot first. Mobile data interfaces (rmnet, ccmni, ...) also carry private 10.x
// addresses but a computer cannot reach them, so they are never shown. Pure Java (no Android classes).

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class LanAddress {
    private LanAddress() {}

    private static final String[] WIFI = {"wlan", "swlan", "ap", "softap", "wl", "eth"};
    private static final String[] NEVER = {"rmnet", "ccmni", "pdp", "tun", "ppp", "dummy", "clat", "v4-", "ipsec",
        "ifb", "ip6", "sit", "gre", "p2p", "lo"};

    static final class Iface {
        final String name;
        final boolean up, loopback;
        final List<InetAddress> addresses;
        Iface(String name, boolean up, boolean loopback, List<InetAddress> addresses) {
            this.name = name; this.up = up; this.loopback = loopback; this.addresses = addresses;
        }
    }

    /** The address to show, like 192.168.1.23, or null (no Wi-Fi / hotspot). */
    static String pick(List<Iface> ifaces) {
        String fallback = null;
        for (Iface i : ifaces) {
            if (!i.up || i.loopback || startsWithAny(i.name, NEVER)) continue;
            String a = firstPrivateIpv4(i.addresses);
            if (a == null) continue;
            if (startsWithAny(i.name, WIFI)) return a;
            if (fallback == null) fallback = a; // e.g. USB tethering
        }
        return fallback;
    }

    /** The phone's interfaces right now. */
    static String find() {
        List<Iface> list = new ArrayList<>();
        try {
            List<NetworkInterface> nis = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface ni : nis) {
                try {
                    list.add(new Iface(ni.getName(), ni.isUp(), ni.isLoopback(), Collections.list(ni.getInetAddresses())));
                } catch (SocketException ignored) {
                    // interface went away while we looked
                }
            }
        } catch (SocketException | NullPointerException e) {
            return null;
        }
        return pick(list);
    }

    private static String firstPrivateIpv4(List<InetAddress> addrs) {
        for (InetAddress a : addrs) {
            if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
        }
        return null;
    }

    private static boolean startsWithAny(String name, String[] prefixes) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String p : prefixes) if (n.startsWith(p)) return true;
        return false;
    }
}
