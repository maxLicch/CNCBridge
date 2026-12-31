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

import it.maxdev.cncbridge.core.BridgeConnection;
import it.maxdev.cncbridge.core.BridgeProtocol;
import it.maxdev.cncbridge.core.CncMachine;
import it.maxdev.cncbridge.core.CncText;
import it.maxdev.cncbridge.core.JobSpec;
import it.maxdev.cncbridge.core.Json;
import it.maxdev.cncbridge.core.SerialPorts;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JMenu;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Giro automatico dell'applicazione ({@code --profile}): finestra, menu a tendina, finestre di dialogo, elenco porte,
 * rete e un job sul simulatore. Serve due volte alla build nativa: con l'agente GraalVM registra ciò che l'eseguibile
 * deve includere, sull'eseguibile finito ne verifica il funzionamento. Non tocca le impostazioni né porte USB reali.
 */
final class NativeProfile {

    private NativeProfile() {}

    /** Da chiamare prima di toccare la grafica: l'eseguibile Windows non ha console e gli errori andrebbero persi. */
    static void openLog(String file) {
        try {
            java.io.PrintStream log = new java.io.PrintStream(new java.io.FileOutputStream(file), true, java.nio.charset.StandardCharsets.UTF_8);
            System.setOut(log);
            System.setErr(log);
        } catch (java.io.IOException ex) { Runtime.getRuntime().exit(3); }
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> { ex.printStackTrace(); Runtime.getRuntime().halt(4); });
    }

    /** Termina il processo: 0 se tutto ha funzionato. */
    static void run() {
        System.out.println("PROFILE: Java " + System.getProperty("java.version") + ", " + System.getProperty("os.name")
                + ", java.home=" + System.getProperty("java.home"));
        // Un componente mancante potrebbe bloccare tutto invece di dare errore
        Thread guard = new Thread(() -> {
            try { Thread.sleep(90_000); } catch (InterruptedException ex) { return; }
            System.err.println("PROFILE: timed out");
            Runtime.getRuntime().halt(2);
        });
        guard.setDaemon(true);
        guard.start();
        Throwable[] edt = {null};
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> { ex.printStackTrace(); edt[0] = ex; });
        try {
            Path file = Files.createTempDirectory("cncbridge-profile").resolve("bridge.properties");
            Files.writeString(file, "serialPort=" + SerialPorts.SIMULATOR + "\nconnectAtStart=true\nnetPort=42119\n");
            BridgeSettings settings = BridgeSettings.load(file);
            splash();
            BridgeWindow[] w = {null};
            SwingUtilities.invokeAndWait(() -> {
                w[0] = new BridgeWindow(settings);
                shield(w[0]);
                w[0].setVisible(true);
                w[0].begin();
            });
            System.out.println("PROFILE: ports " + SerialPorts.list());
            waitFor("CNC", () -> w[0].controller().isSettled() && !w[0].controller().settings().isEmpty());
            SwingUtilities.invokeAndWait(() -> popups(w[0], true));
            SwingUtilities.invokeAndWait(() -> popups(w[0], false));
            System.out.println("PROFILE: menu");
            Thread.sleep(500);
            SwingUtilities.invokeAndWait(() -> {
                dialog(w[0], JOptionPane.WARNING_MESSAGE);
                dialog(w[0], JOptionPane.ERROR_MESSAGE);
            });
            System.out.println("PROFILE: dialogs");
            SwingUtilities.invokeAndWait(() -> languages(w[0]));
            if (AppInfo.libraries().get(0).name().equals("FlatLaf")) throw new IllegalStateException("library versions not readable from pom.xml");
            SwingUtilities.invokeAndWait(() -> { SplashWindow.showAbout(w[0]); SplashWindow.closeAbout(); });
            SwingUtilities.invokeAndWait(NativeProfile::clipboard);
            network(settings, w[0]);
            click(w[0]);
            if (edt[0] != null) throw new IllegalStateException(edt[0]);
            System.out.println("PROFILE: OK");
            Runtime.getRuntime().exit(0);
        } catch (Throwable ex) {
            ex.printStackTrace();
            System.err.println("PROFILE: FAILED");
            Runtime.getRuntime().exit(1);
        }
    }

    /** La splash usa classi e risorse proprie: senza questo giro l'eseguibile nativo potrebbe non averle. */
    private static void splash() throws Exception {
        if (AppInfo.version().equals("?")) throw new IllegalStateException("version not readable from pom.xml");
        boolean[] closed = {false};
        SwingUtilities.invokeAndWait(() -> {
            SplashWindow s = new SplashWindow();
            s.open();
            s.closeWhenReady(() -> closed[0] = true);
        });
        waitFor("splash, version " + AppInfo.version() + (AppInfo.hasBuild() ? ", build " + AppInfo.build() : ""), () -> closed[0]);
    }

    /** Prova menu e testi in ogni lingua: così l'eseguibile nativo le include tutte, anche i testi di Java. */
    private static void languages(BridgeWindow w) {
        JMenu menu = w.getJMenuBar().getMenu(0);
        for (boolean light : new boolean[]{true, false}) {
            menu.getPopupMenu().setLightWeightPopupEnabled(light);
            menu.setPopupMenuVisible(true);
            menu.setPopupMenuVisible(false);
        }
        List<String> order = List.of("it", "es", "en"), cancel = new java.util.ArrayList<>();
        for (String code : order) {
            CncText.use(code);
            JComponent.setDefaultLocale(Locale.getDefault());
            com.formdev.flatlaf.FlatLightLaf.setup();
            dialog(w, JOptionPane.WARNING_MESSAGE);
            cancel.add(String.valueOf(UIManager.getString("OptionPane.cancelButtonText", Locale.getDefault())));
            System.out.println("PROFILE: language " + code + ": " + CncText.get("btn.go") + " / " + cancel.get(cancel.size() - 1));
        }
        // I testi di Java dipendono dal JDK: diverse distribuzioni di GraalVM non hanno italiano e spagnolo
        if (!cancel.equals(List.of("Annulla", "Cancelar", "Cancel")))
            System.out.println("PROFILE: note, this JDK does not translate the standard buttons");
        if (!CncText.getIn("it", "btn.go").equals("Avvia fase") || !CncText.getIn("es", "btn.go").equals("Iniciar fase")
                || !CncText.getIn("en", "btn.go").equals("Start phase")) throw new IllegalStateException("missing language");
    }

    private interface Check { boolean ok(); }

    private static void waitFor(String what, Check c) throws Exception {
        for (int i = 0; i < 600; i++) { if (c.ok()) { System.out.println("PROFILE: " + what); return; } Thread.sleep(50); }
        throw new IllegalStateException("waiting for " + what);
    }

    /** Clic e chiusura da parte dell'utente renderebbero il giro incompleto senza che si noti. */
    private static void shield(BridgeWindow w) {
        w.setTitle("CNCBridge - automatic check, do not touch");
        for (var l : w.getWindowListeners()) w.removeWindowListener(l);
        w.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) {
                System.err.println("PROFILE: window closed before the end");
                Runtime.getRuntime().halt(5);
            }
        });
        javax.swing.JPanel glass = new javax.swing.JPanel();
        glass.setOpaque(false);
        glass.addMouseListener(new java.awt.event.MouseAdapter() { });
        w.setGlassPane(glass);
        glass.setVisible(true);
    }

    /** @param light false forza i menu in una finestra propria, che in Windows segue un percorso nativo diverso */
    private static void popups(Container c, boolean light) {
        for (Component x : c.getComponents()) {
            if (x instanceof JComboBox<?> b && b.isShowing()) { b.setEnabled(true); b.setLightWeightPopupEnabled(light); b.showPopup(); b.paintImmediately(0, 0, 500, 100); b.hidePopup(); }
            if (x instanceof Container y) popups(y, light);
        }
    }

    /** Copia e rilegge, poi rimette il testo che c'era. Appunti occupati da altri: non è un difetto dell'eseguibile. */
    private static void clipboard() {
        try {
            String before = SystemClipboard.read();
            SystemClipboard.write("CNCBridge");
            String copied = SystemClipboard.read();
            if (before != null) SystemClipboard.write(before);
            System.out.println("PROFILE: clipboard " + ("CNCBridge".equals(copied) ? "ok" : "changed by another program"));
        } catch (IllegalStateException ex) { System.out.println("PROFILE: clipboard busy, test skipped: " + ex); }
    }

    private static void dialog(Window owner, int type) {
        Timer close = new Timer(600, e -> { for (Window d : owner.getOwnedWindows()) d.dispose(); });
        close.setRepeats(false);
        close.start();
        JOptionPane.showConfirmDialog(owner, "Check", "CNCBridge", JOptionPane.OK_CANCEL_OPTION, type);
    }

    /** Un editor finto entra, manda un job e riceve l'avanzamento. */
    private static void network(BridgeSettings settings, BridgeWindow w) throws Exception {
        boolean[] in = {false};
        BridgeConnection c = new BridgeConnection(new Socket("127.0.0.1", settings.netPort), new BridgeConnection.Handler() {
            @Override public void onMessage(BridgeConnection x, Map<String, Object> m) {
                String t = Json.str(m, "t", "");
                if (t.equals("hello")) x.send(Json.obj("t", "auth", "client", "profile", "name", "profile",
                        "proof", BridgeProtocol.proof(settings.token, Json.str(m, "nonce", ""), "profile")));
                if (t.equals("welcome")) in[0] = true;
            }
            @Override public void onClosed(BridgeConnection x, String reason) { }
        }, 1 << 20);
        c.start();
        waitFor("network", () -> in[0]);
        Map<String, Object> job = BridgeProtocol.encode(new JobSpec("p", "Profile", List.of(
                new JobSpec.Phase("Phase", "bit", List.of("G21 G90", "M3 S1000", "G1 X1 F2000", "M5", "M2")))));
        job.put("t", "cmd"); job.put("id", 1); job.put("op", "loadJob");
        c.send(job);
        waitFor("job received", () -> w.controller().job().waiting());
        w.controller().zero("Z");
        waitFor("Z zero", () -> w.controller().job().zeroZDone() && w.controller().isSettled());
        w.controller().continueJob();
        waitFor("job completed", () -> w.controller().job().state() == CncMachine.JobState.FINISHED);
        c.close("");
    }

    private static void click(Container c) throws Exception {
        for (Component x : c.getComponents()) {
            if (x instanceof JButton b && b.getText().equals("X+")) SwingUtilities.invokeAndWait(b::doClick);
            if (x instanceof Container y) click(y);
        }
    }
}
