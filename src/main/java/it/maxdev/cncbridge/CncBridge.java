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

import com.formdev.flatlaf.FlatLightLaf;
import it.maxdev.cncbridge.core.CncText;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/** Punto di ingresso: finestra di supervisione e server di rete. */
public final class CncBridge {

    private CncBridge() {}

    public static void main(String[] args) {
        boolean profile = args.length > 0 && args[0].equals("--profile");
        if (profile && args.length > 1) NativeProfile.openLog(args[1]);
        // Nell'eseguibile nativo java.home non esiste, ma AWT cerca i font in java.home/lib: vale la cartella dell'exe
        if (System.getProperty("java.home") == null) {
            // Java lo attiva da solo unicamente se avviato da java.exe: senza, Windows sfoca la finestra con lo zoom dello schermo
            if (System.getProperty("sun.java2d.dpiaware") == null) System.setProperty("sun.java2d.dpiaware", "true");
            System.setProperty("java.home", ProcessHandle.current().info().command()
                    .map(c -> java.nio.file.Path.of(c).toAbsolutePath().getParent().toString()).orElse("."));
        }
        // La lingua va scelta prima di qualsiasi componente grafico
        BridgeSettings settings = profile ? null : BridgeSettings.load(BridgeSettings.defaultFile());
        CncText.use(profile ? CncText.DEFAULT_LANGUAGE : settings.language);
        FlatLightLaf.setup();
        UIManager.put("Button.arc", 12);
        UIManager.put("Component.arc", 8);
        if (profile) { NativeProfile.run(); return; }
        SwingUtilities.invokeLater(() -> {
            SplashWindow splash = new SplashWindow();
            splash.open();
            // In un secondo evento, così la splash è già sullo schermo mentre si costruisce la finestra
            SwingUtilities.invokeLater(() -> {
                try {
                    BridgeWindow w = new BridgeWindow(settings);
                    // Rete e CNC si attivano solo quando la finestra di supervisione è visibile
                    splash.closeWhenReady(() -> { w.setVisible(true); w.begin(); });
                } catch (RuntimeException | Error ex) {
                    splash.dispose();       // altrimenti resterebbe aperta da sola
                    throw ex;
                }
            });
        });
    }
}
