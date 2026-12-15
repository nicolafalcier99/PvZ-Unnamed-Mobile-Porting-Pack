package io.github.wszqkzqk.pvzportable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The address the phone shows: a private IPv4 on Wi-Fi or the phone's own hotspot, never mobile data. */
public class LanAddressTest {
    private static LanAddress.Iface iface(String name, boolean up, boolean loopback, String... addrs) throws Exception {
        List<InetAddress> list = new ArrayList<>();
        for (String a : addrs) list.add(InetAddress.getByName(a));
        return new LanAddress.Iface(name, up, loopback, list);
    }

    @Test public void wifi_isPickedOverMobileData() throws Exception {
        assertEquals("192.168.1.23", LanAddress.pick(Arrays.asList(
            iface("lo", true, true, "127.0.0.1"),
            iface("rmnet_data0", true, false, "10.120.4.7"),
            iface("wlan0", true, false, "fe80::1", "192.168.1.23"))));
    }

    @Test public void hotspot_isPicked() throws Exception {
        assertEquals("10.161.42.1", LanAddress.pick(Arrays.asList(
            iface("rmnet_data1", true, false, "10.33.1.2"),
            iface("swlan0", true, false, "10.161.42.1"))));
    }

    @Test public void onlyMobileData_isNoAddress() throws Exception {
        assertNull(LanAddress.pick(Arrays.asList(
            iface("lo", true, true, "127.0.0.1"),
            iface("rmnet_data0", true, false, "10.120.4.7"),
            iface("ccmni0", true, false, "10.1.1.1"))));
    }

    @Test public void downOrPublicOrIpv6Only_isSkipped() throws Exception {
        assertNull(LanAddress.pick(Arrays.asList(
            iface("wlan0", false, false, "192.168.1.23"),
            iface("wlan1", true, false, "8.8.8.8"),
            iface("wlan2", true, false, "fd00::5"))));
    }

    @Test public void otherLocalInterface_isAFallback() throws Exception {
        assertEquals("192.168.42.129", LanAddress.pick(Arrays.asList(
            iface("rndis0", true, false, "192.168.42.129"))));
    }
}
