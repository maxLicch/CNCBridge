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

import it.maxdev.cncbridge.core.CncText;

import javax.swing.JComponent;
import javax.swing.JWindow;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.LinearGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;

/**
 * Schermata iniziale animata: la fresa gira, asporta il rame e lancia trucioli. È tutta disegnata, senza immagini da caricare:
 * nitida a ogni ingrandimento e senza nulla da aggiungere all'eseguibile nativo.
 * L'animazione parte quando la finestra principale è pronta; un clic la salta. Va usata solo sull'EDT.
 */
final class SplashWindow extends JWindow {

    private static final int WIDTH = 440, HEIGHT = 276, MARGIN = 20, DURATION_MS = 2300;
    /** Dal piano della scheda allo schermo: vista dall'alto, inclinata. */
    private static final AffineTransform BOARD = new AffineTransform(0.94, -0.26, 0.62, 0.50, 14, 104);
    /** Una pista: gli altri giri sono la stessa, spostata. */
    private static final double[][] TRACK = {{24, 24}, {110, 24}, {146, 60}, {236, 60}, {272, 24}, {372, 24}};
    private static final int TRACKS = 4, STEP = 27;
    private static final double TRACK_LENGTH = length();
    private static final Color ACCENT = new Color(0xF2A65A);
    /** Vetronite: il materiale che resta scoperto dove la fresa ha tolto il rame. */
    private static final Color SUBSTRATE = new Color(0xD8CB96);
    private static final int CHIPS = 46, CHIP_LIFE_MS = 420;

    private final Timer clock = new Timer(16, e -> tick());
    private long     startedAt;
    private double   progress;
    private Runnable onDone;
    private boolean  skipped;
    private static SplashWindow about;       // finestra Informazioni aperta, se c'è
    private final boolean withLibraries;     // vero solo in Informazioni
    private final KeyEventDispatcher escape = this::onKey;

    SplashWindow() { this(null); }

    /** @param owner null all'avvio; altrimenti la finestra da cui si apre Informazioni */
    private SplashWindow(Window owner) {
        super(owner);
        withLibraries = owner != null;
        if (withLibraries) KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(escape);
        JComponent canvas = new JComponent() {
            @Override protected void paintComponent(Graphics g) { draw((Graphics2D) g.create()); }
        };
        canvas.setPreferredSize(new Dimension(WIDTH, HEIGHT + (withLibraries ? librariesHeight() : 0)));
        canvas.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { if (withLibraries) dispose(); else { skipped = true; finish(); } }
        });
        setContentPane(canvas);
        pack();
        setLocationRelativeTo(null);
    }

    /** Mostra la finestra e la disegna subito, prima che l'EDT sia occupato a costruire quella principale. */
    void open() {
        setVisible(true);
        JComponent c = (JComponent) getContentPane();
        c.paintImmediately(0, 0, c.getWidth(), c.getHeight());
        Toolkit.getDefaultToolkit().sync();
    }

    /** La finestra principale è pronta: finita l'animazione (o al clic) esegue {@code action} e chiude la splash. */
    void closeWhenReady(Runnable action) {
        onDone = action;
        if (skipped) { finish(); return; }
        startedAt = System.nanoTime();
        clock.start();
    }

    private void tick() {
        progress = Math.min(1, (System.nanoTime() - startedAt) / (DURATION_MS * 1e6));
        getContentPane().repaint();
        if (progress >= 1) { clock.stop(); finish(); }
    }

    private void finish() {
        if (onDone == null) return;          // clic arrivato prima che la finestra sia pronta, o già chiusa
        Runnable action = onDone;
        onDone = null;
        clock.stop();
        try { action.run(); } finally { dispose(); }
    }

    // ===== Informazioni (menu Aiuto) =====

    /** Mostra la splash con in basso le librerie; resta aperta fino a un clic o a Esc e non blocca le altre finestre. */
    static void showAbout(Window owner) {
        if (about != null) { about.toFront(); return; }
        about = new SplashWindow(owner);
        about.open();
        about.startedAt = System.nanoTime();
        about.clock.start();
    }

    static void closeAbout() { if (about != null) about.dispose(); }

    @Override public void dispose() {
        clock.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(escape);
        if (about == this) about = null;
        super.dispose();
    }

    /** Titolo più una riga per componente. */
    private static int librariesHeight() { return 41 + 17 * AppInfo.libraries().size(); }

    private boolean onKey(KeyEvent e) {
        if (e.getID() != KeyEvent.KEY_PRESSED || e.getKeyCode() != KeyEvent.VK_ESCAPE) return false;
        dispose();
        return true;
    }

    // ===== Disegno =====

    private void draw(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0, 0, new Color(0x1B2A41), WIDTH, HEIGHT, new Color(0x080D16)));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        drawBoard(g);
        Point2D tip = tipAt(progress);
        drawChips(g, false);
        drawTool(g, tip.getX(), tip.getY());
        drawChips(g, true);

        g.setPaint(new GradientPaint(0, HEIGHT - 134, new Color(8, 13, 22, 0), 0, HEIGHT - 84, new Color(8, 13, 22, 235)));
        g.fillRect(0, HEIGHT - 134, WIDTH, 134);
        drawTexts(g);

        g.setColor(new Color(0x24344D));
        g.fillRect(0, HEIGHT - 3, WIDTH, 3);
        g.setColor(ACCENT);
        g.fill(new Rectangle2D.Double(0, HEIGHT - 3, WIDTH * progress, 3));
        if (withLibraries) drawLibraries(g);
        g.dispose();
    }

    /** Scheda di rame con le piste incise finora: il solco ha un lato in ombra, uno in luce e il fondo di vetronite. */
    private void drawBoard(Graphics2D g) {
        Shape top = new Rectangle2D.Double(0, 0, 396, 190);
        Graphics2D side = (Graphics2D) g.create();
        side.translate(0, 9);
        side.setColor(new Color(0x3A2A12));
        side.fill(BOARD.createTransformedShape(top));
        side.dispose();
        g.setPaint(new LinearGradientPaint(0, 0, WIDTH, 170, new float[]{0, 0.45f, 1},
                new Color[]{new Color(0x8A4F1D), new Color(0xD98A3D), new Color(0x7A4216)}));
        g.fill(BOARD.createTransformedShape(top));

        double done = progress * TRACKS * TRACK_LENGTH;
        for (int i = 0; i < TRACKS; i++) {
            stroke(g, full(i), new Color(90, 45, 10, 70), 1.5f);
            if (done <= i * TRACK_LENGTH) continue;
            Path2D.Double cut = new Path2D.Double();
            follow(i, Math.min(TRACK_LENGTH, done - i * TRACK_LENGTH), cut);
            Shape s = BOARD.createTransformedShape(cut);
            stroke(g, shifted(s, 0.9), new Color(255, 214, 160, 170), 6f);
            stroke(g, s, new Color(0x4A2608), 6f);
            stroke(g, shifted(s, 0.8), SUBSTRATE, 4f);
        }
    }

    private static Shape shifted(Shape s, double dy) {
        return AffineTransform.getTranslateInstance(0, dy).createTransformedShape(s);
    }

    /** Posizione della punta sullo schermo a un certo avanzamento (0-1). */
    private static Point2D tipAt(double progress) {
        double done = progress * TRACKS * TRACK_LENGTH;
        int track = (int) Math.min(TRACKS - 1, done / TRACK_LENGTH);
        double[] at = follow(track, done - track * TRACK_LENGTH, new Path2D.Double());
        return BOARD.transform(new Point2D.Double(at[0], at[1]), null);
    }

    /** Trucioli di rame: ognuno nasce dov'era la punta, vola ad arco, ricade e riparte. */
    private void drawChips(Graphics2D g, boolean front) {
        double now = progress * DURATION_MS;
        for (int i = 0; i < CHIPS; i++) {
            if ((i % 2 == 0) != front) continue;
            double offset = CHIP_LIFE_MS * (double) i / CHIPS;
            long round = (long) Math.floor((now - offset) / CHIP_LIFE_MS);
            if (round < 0) continue;
            double born = round * CHIP_LIFE_MS + offset, age = (now - born) / CHIP_LIFE_MS;
            java.util.Random rnd = new java.util.Random(i * 7919L + round * 104729L);
            Point2D from = tipAt(born / DURATION_MS);
            double side = (rnd.nextDouble() - 0.5) * 84, up = 18 + rnd.nextDouble() * 30, size = 2.2 + rnd.nextDouble() * 2.6;
            double x = from.getX() + side * age, y = from.getY() - up * 4 * age * (1 - age) + 8 * age;
            Graphics2D c = (Graphics2D) g.create();
            c.translate(x, y);
            c.rotate(rnd.nextDouble() * 6 + age * 14);
            int alpha = (int) (255 * Math.min(1, (1 - age) * 3));
            Color base = i % 3 == 0 ? new Color(0xFFD9A0) : i % 3 == 1 ? new Color(0xE8944A) : new Color(0xB5652A);
            c.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), alpha));
            c.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            c.draw(new Arc2D.Double(-size, -size, size * 2, size * 1.6, 20, 150, Arc2D.OPEN));   // ricciolo
            c.dispose();
        }
    }

    /** Mandrino, pinza e fresa con i taglienti a elica che ruotano. */
    private void drawTool(Graphics2D g, double x, double y) {
        g.setColor(new Color(20, 8, 0, 90));                                    // ombra sulla scheda
        g.fill(new Ellipse2D.Double(x - 4, y - 3, 26, 8));

        double turn = progress * DURATION_MS / 95 % 1;
        Path2D.Double cutter = new Path2D.Double();
        cutter.moveTo(x - 1.5, y + 1); cutter.lineTo(x + 1.5, y + 1);
        cutter.lineTo(x + 5, y - 7); cutter.lineTo(x + 5, y - 32); cutter.lineTo(x - 5, y - 32); cutter.lineTo(x - 5, y - 7);
        cutter.closePath();
        metal(g, x, 5, cutter);
        Graphics2D flutes = (Graphics2D) g.create();
        flutes.clip(cutter);
        for (double fy = y + 14 - turn * 11; fy > y - 48; fy -= 11) {            // l'elica sembra salire mentre gira
            stroke(flutes, new Line2D.Double(x - 7, fy, x + 7, fy - 11), new Color(0x2B333F), 3.2f);
            stroke(flutes, new Line2D.Double(x - 7, fy + 2.4, x + 7, fy - 8.6), new Color(255, 255, 255, 210), 1f);
        }
        flutes.dispose();
        metal(g, x, 5, quad(x, y - 31, 5, y - 44, 5));
        metal(g, x, 11, quad(x, y - 44, 8, y - 54, 11));
        metal(g, x, 11, quad(x, y - 54, 11, y - 66, 11));
        double nut = Math.cos(turn * Math.PI * 2) * 6;                           // spigoli del dado della pinza
        g.setColor(new Color(50, 58, 70, 170));
        g.fill(new Rectangle2D.Double(x + nut - 0.6, y - 66, 1.2, 12));
        g.fill(new Rectangle2D.Double(x - nut - 0.6, y - 66, 1.2, 12));
        g.setPaint(new LinearGradientPaint((float) x - 21, 0, (float) x + 21, 0, new float[]{0, 0.35f, 1},
                new Color[]{new Color(0x1D2634), new Color(0x5C6C84), new Color(0x121925)}));
        g.fill(new Rectangle2D.Double(x - 21, -10, 42, Math.max(0, y - 66 + 10)));
        g.setColor(new Color(0x0E141E));
        g.fill(new Rectangle2D.Double(x - 21, y - 75, 42, 1.5));
    }

    private static Shape quad(double x, double y1, double half1, double y2, double half2) {
        Path2D.Double p = new Path2D.Double();
        p.moveTo(x - half1, y1); p.lineTo(x + half1, y1); p.lineTo(x + half2, y2); p.lineTo(x - half2, y2);
        p.closePath();
        return p;
    }

    private static void metal(Graphics2D g, double x, double half, Shape s) {
        g.setPaint(new LinearGradientPaint((float) (x - half), 0, (float) (x + half), 0, new float[]{0, 0.35f, 1},
                new Color[]{new Color(0x7C8796), new Color(0xF4F8FC), new Color(0x56606E)}));
        g.fill(s);
    }

    private static void drawTexts(Graphics2D g) {
        Font base = UIManager.getFont("Label.font");
        if (base == null) base = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        g.setFont(base.deriveFont(Font.BOLD, 27f));
        g.setColor(Color.WHITE);
        g.drawString(AppInfo.name(), MARGIN, HEIGHT - 74);
        g.setFont(base.deriveFont(Font.PLAIN, 11f));
        g.setColor(ACCENT);
        g.drawString(AppInfo.copyright(), MARGIN + 1, HEIGHT - 55);
        g.setColor(new Color(0xDCE6F2));
        right(g, AppInfo.hasBuild() ? CncText.get("splash.version", AppInfo.version(), AppInfo.build())
                                 : CncText.get("splash.versionNoBuild", AppInfo.version()), HEIGHT - 71);
        g.setColor(new Color(0x94A5BB));
        right(g, AppInfo.license(), HEIGHT - 55);
        g.setColor(new Color(0xDCE6F2));
        String[] lines = CncText.get("splash.disclaimer").split("\n");
        float size = 11f;                               // le traduzioni hanno lunghezze diverse: le righe devono starci
        int widest;
        do {
            size -= 0.25f;
            g.setFont(base.deriveFont(Font.PLAIN, size));
            widest = 0;
            for (String line : lines) widest = Math.max(widest, g.getFontMetrics().stringWidth(line));
        } while (size > 7 && widest > WIDTH - 2 * MARGIN);
        for (int i = 0; i < lines.length; i++) g.drawString(lines[i], MARGIN + 1, HEIGHT - 32 + i * 15);
    }

    /** Fascia sotto la splash, solo in Informazioni. */
    private static void drawLibraries(Graphics2D g) {
        Font base = UIManager.getFont("Label.font");
        if (base == null) base = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        g.setColor(new Color(0x0B1220));
        g.fillRect(0, HEIGHT, WIDTH, librariesHeight());
        g.setFont(base.deriveFont(Font.BOLD, 10.5f));
        g.setColor(new Color(0xF2A65A));
        g.drawString(CncText.get("about.libraries"), MARGIN + 1, HEIGHT + 22);
        g.setFont(base.deriveFont(Font.PLAIN, 10.5f));
        String close = CncText.get("about.close");
        g.setColor(new Color(0x94A5BB));
        g.drawString(close, WIDTH - MARGIN - g.getFontMetrics().stringWidth(close), HEIGHT + 22);
        int row = HEIGHT + 42;
        for (AppInfo.Library l : AppInfo.libraries()) {
            g.setColor(Color.WHITE);
            g.drawString(l.name(), MARGIN + 1, row);
            g.setColor(new Color(0xD5E6DC));
            g.drawString(l.license(), MARGIN + 126, row);
            g.setColor(new Color(0x94A5BB));
            g.drawString(l.site(), WIDTH - MARGIN - g.getFontMetrics().stringWidth(l.site()), row);
            row += 17;
        }
    }

    private static void right(Graphics2D g, String text, int y) {
        g.drawString(text, WIDTH - MARGIN - g.getFontMetrics().stringWidth(text), y);
    }

    private static void stroke(Graphics2D g, Shape s, Color color, float width) {
        g.setColor(color);
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(s);
    }

    // ===== Percorso =====

    private static double length() {
        double l = 0;
        for (int i = 1; i < TRACK.length; i++) l += Math.hypot(TRACK[i][0] - TRACK[i - 1][0], TRACK[i][1] - TRACK[i - 1][1]);
        return l;
    }

    private static Shape full(int track) {
        Path2D.Double p = new Path2D.Double();
        follow(track, TRACK_LENGTH, p);
        return BOARD.createTransformedShape(p);
    }

    /** Percorre la pista per {@code distance}, a giri alterni nei due versi come farebbe la macchina. */
    private static double[] follow(int track, double distance, Path2D.Double path) {
        boolean back = track % 2 == 1;
        double[] at = null;
        for (int i = 0; i < TRACK.length; i++) {
            double[] p = TRACK[back ? TRACK.length - 1 - i : i];
            double[] next = {p[0], p[1] + track * STEP};
            if (at == null) { path.moveTo(next[0], next[1]); at = next; continue; }
            double step = Math.hypot(next[0] - at[0], next[1] - at[1]);
            double part = Math.min(1, distance / step);
            at = new double[]{at[0] + (next[0] - at[0]) * part, at[1] + (next[1] - at[1]) * part};
            path.lineTo(at[0], at[1]);
            distance -= step;
            if (distance <= 0) break;
        }
        return at;
    }
}
