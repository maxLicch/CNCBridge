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

import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;

/**
 * Appunti di sistema, solo testo. In Windows un solo programma alla volta può aprirli e la cronologia o il desktop
 * remoto li occupano per qualche istante dopo ogni copia: si riprova per circa mezzo secondo.
 */
final class SystemClipboard {

    private static final int ATTEMPTS = 12, PAUSE_MS = 40;

    private SystemClipboard() {}

    /** @throws IllegalStateException se restano occupati */
    static void write(String text) {
        for (int i = 1; ; i++) {
            try { clipboard().setContents(new StringSelection(text), null); return; }
            catch (IllegalStateException ex) { if (i == ATTEMPTS) throw ex; pause(); }
        }
    }

    /** Testo negli appunti, null se non contengono testo. */
    static String read() {
        for (int i = 1; ; i++) {
            try { return (String) clipboard().getData(DataFlavor.stringFlavor); }
            catch (UnsupportedFlavorException ex) { return null; }
            catch (IllegalStateException | IOException ex) {
                if (i == ATTEMPTS) throw new IllegalStateException(ex);
                pause();
            }
        }
    }

    private static Clipboard clipboard() { return Toolkit.getDefaultToolkit().getSystemClipboard(); }

    private static void pause() {
        try { Thread.sleep(PAUSE_MS); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }
}
