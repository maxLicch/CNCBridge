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
package it.maxdev.cncbridge.core;

import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

/** Testi dell'applicazione: inglese (messages.properties, predefinito), italiano (_it) e spagnolo (_es). */
public final class CncText {
    public static final String DEFAULT_LANGUAGE = "en";
    public static final List<String> LANGUAGES = List.of("en", "it", "es");

    private static volatile ResourceBundle bundle = load(DEFAULT_LANGUAGE);

    private CncText() {}

    /** L'inglese è il file di base: chiesto con Locale.ROOT, altrimenti Java ripiegherebbe sulla lingua di sistema. */
    private static ResourceBundle load(String code) {
        return ResourceBundle.getBundle("it.maxdev.cncbridge.messages", code.equals("en") ? Locale.ROOT : Locale.forLanguageTag(code));
    }

    /** Lingua valida, o quella predefinita se il codice è sconosciuto. */
    public static String supported(String code) { return LANGUAGES.contains(code) ? code : DEFAULT_LANGUAGE; }

    /**
     * Imposta la lingua, anche per i testi di Java (Annulla, Sì/No). I numeri restano nel formato del sistema.
     * Da chiamare all'avvio, prima di creare componenti Swing.
     */
    public static void use(String code) {
        String c = supported(code);
        Locale format = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.forLanguageTag(c));
        Locale.setDefault(Locale.Category.FORMAT, format);
        bundle = load(c);
    }

    public static String get(String key) { return get(bundle, key); }

    public static String get(String key, Object... args) { return MessageFormat.format(get(key), args); }

    /** Testo in una lingua diversa da quella in uso. */
    public static String getIn(String code, String key) { return get(load(supported(code)), key); }

    private static String get(ResourceBundle b, String key) {
        try { return b.getString(key); }
        catch (MissingResourceException ex) { return '!' + key + '!'; }
    }
}
