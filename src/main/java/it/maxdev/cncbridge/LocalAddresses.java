/*
 * Copyright 2027 Massimiliano Licchiello
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package it.maxdev.cncbridge;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Indirizzi IPv4 di questo computer. Il primario è quello usato dal sistema per uscire sulla rete; gli altri (schede
 * virtuali, VPN, seconda scheda) e il nome del computer sono secondari.
 */
record LocalAddresses(String primary, List<String> secondary) {

    static LocalAddresses find() {
        List<String> all = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && !all.contains(a.getHostAddress())) all.add(a.getHostAddress());
            }
        } catch (SocketException ignored) { /* resta almeno il nome del computer */ }
        String primary = outgoing();
        if (primary.isEmpty() || !all.contains(primary)) primary = all.isEmpty() ? "" : all.get(0);
        all.remove(primary);
        String name = BridgeSettings.computerName();
        if (primary.isEmpty()) primary = name; else all.add(name);
        return new LocalAddresses(primary, List.copyOf(all));
    }

    /** Il "collegamento" UDP serve solo a chiedere al sistema quale scheda userebbe: non parte alcun pacchetto. */
    private static String outgoing() {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{8, 8, 8, 8}), 53));
            InetAddress a = s.getLocalAddress();
            return a.isAnyLocalAddress() ? "" : a.getHostAddress();
        } catch (IOException | RuntimeException ex) { return ""; }    // nessuna rete
    }
}
