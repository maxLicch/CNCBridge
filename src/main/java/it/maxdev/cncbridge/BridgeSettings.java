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

import it.maxdev.cncbridge.core.BridgeProtocol;
import it.maxdev.cncbridge.core.CncText;
import it.maxdev.cncbridge.core.SerialPorts;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Impostazioni in {@code ~/.cncbridge/bridge.properties}. */
public final class BridgeSettings {
    /** en, it oppure es. */
    public String  language = CncText.DEFAULT_LANGUAGE;
    public String  serialPort = "";
    public int     baud = 115200;
    /** Spento finché non lo sceglie l'utente. */
    public boolean autoConnect = false;
    public int     netPort = BridgeProtocol.DEFAULT_PORT;
    public volatile String token = BridgeProtocol.newToken();
    /** true: ogni fase parte solo dal pulsante di questa finestra, davanti alla macchina. */
    public volatile boolean confirmHere = true;
    public double  safeZ = 2, jogFeedXy = 800, jogFeedZ = 200, jogStep = 1;
    /** Posizione e dimensioni della finestra; larghezza 0 = non ancora salvate. */
    public int     winX, winY, winW, winH;
    public boolean winMax;

    /** Riceve il motivo se il file non può essere scritto. */
    public java.util.function.Consumer<String> onError = System.err::println;

    private final Path file;

    private BridgeSettings(Path file) { this.file = file; }

    public Path file() { return file; }

    public static Path defaultFile() { return Path.of(System.getProperty("user.home"), ".cncbridge", "bridge.properties"); }

    public static BridgeSettings load(Path file) {
        BridgeSettings s = new BridgeSettings(file);
        Properties p = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { p.load(r); }
            catch (IOException | IllegalArgumentException ex) { System.err.println("Unreadable settings: " + ex.getMessage()); }
        }
        s.language    = CncText.supported(p.getProperty("language", s.language).trim());
        s.serialPort  = SerialPorts.canonical(p.getProperty("serialPort", s.serialPort));
        s.baud        = (int) num(p, "baud", s.baud);
        s.autoConnect = Boolean.parseBoolean(p.getProperty("connectAtStart", "false"));
        s.netPort     = (int) num(p, "netPort", s.netPort);
        s.token       = p.getProperty("token", s.token);
        s.confirmHere = Boolean.parseBoolean(p.getProperty("confirmHere", "true"));
        s.safeZ = num(p, "safeZ", s.safeZ); s.jogFeedXy = num(p, "jogFeedXy", s.jogFeedXy); s.jogFeedZ = num(p, "jogFeedZ", s.jogFeedZ);
        s.jogStep = num(p, "jogStep", s.jogStep);
        s.winX = (int) num(p, "window.x", 0); s.winY = (int) num(p, "window.y", 0);
        s.winW = (int) num(p, "window.width", 0); s.winH = (int) num(p, "window.height", 0);
        s.winMax = Boolean.parseBoolean(p.getProperty("window.maximized", "false"));
        if (s.token.isBlank()) s.token = BridgeProtocol.newToken();
        return s;
    }

    private static double num(Properties p, String k, double def) {
        try { return Double.parseDouble(p.getProperty(k, String.valueOf(def))); }
        catch (NumberFormatException ex) { return def; }
    }

    public void save() {
        Properties p = new Properties();
        p.setProperty("language", language);
        p.setProperty("serialPort", serialPort); p.setProperty("baud", String.valueOf(baud));
        p.setProperty("connectAtStart", String.valueOf(autoConnect)); p.setProperty("netPort", String.valueOf(netPort));
        p.setProperty("token", token); p.setProperty("confirmHere", String.valueOf(confirmHere));
        p.setProperty("safeZ", String.valueOf(safeZ)); p.setProperty("jogFeedXy", String.valueOf(jogFeedXy));
        p.setProperty("jogFeedZ", String.valueOf(jogFeedZ));
        p.setProperty("jogStep", String.valueOf(jogStep));
        p.setProperty("window.x", String.valueOf(winX)); p.setProperty("window.y", String.valueOf(winY));
        p.setProperty("window.width", String.valueOf(winW)); p.setProperty("window.height", String.valueOf(winH));
        p.setProperty("window.maximized", String.valueOf(winMax));
        try {
            // File temporaneo e poi sostituzione: se manca la corrente a metà, resta valido il file precedente
            Path dir = file.toAbsolutePath().getParent(), tmp = dir.resolve(file.getFileName() + ".tmp");
            Files.createDirectories(dir);
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) { p.store(w, "CNCBridge"); }
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) { onError.accept(CncText.get("cfg.failed", String.valueOf(ex.getMessage()))); }
    }

    public static String computerName() {
        try { return InetAddress.getLocalHost().getHostName(); }
        catch (UnknownHostException ex) { return "cncbridge"; }
    }
}
