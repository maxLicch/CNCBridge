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

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** Icone dei pulsanti piccoli, disegnate: nitide a ogni ingrandimento e indipendenti dai font installati. */
enum SmallIcon implements Icon {
    COPY, NEW, SAVE, DONE;

    private static final int SIZE = 16;

    @Override public int getIconWidth()  { return SIZE; }
    @Override public int getIconHeight() { return SIZE; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.translate(x, y);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.setColor(!c.isEnabled() ? new Color(175, 180, 188) : this == DONE ? new Color(40, 130, 80) : new Color(70, 80, 95));
        switch (this) {
            case COPY -> {                                    // due fogli sovrapposti
                g2.draw(new RoundRectangle2D.Double(5.5, 5.5, 8.5, 8.5, 2.5, 2.5));
                line(g2, 3.5, 10.5, 2, 10.5, 2, 2, 10.5, 2, 10.5, 3.5);
            }
            case NEW -> {                                     // freccia circolare
                g2.draw(new Arc2D.Double(2.5, 2.5, 11, 11, 50, 290, Arc2D.OPEN));
                line(g2, 11.8, 0.9, 11.8, 4.1, 8.6, 4.1);
            }
            case SAVE -> {                                    // dischetto
                line(g2, 2, 2, 11, 2, 14, 5, 14, 14, 2, 14, 2, 2);
                line(g2, 5, 2, 5, 5.5, 10, 5.5, 10, 2);
                line(g2, 4.5, 14, 4.5, 9, 11.5, 9, 11.5, 14);
            }
            case DONE -> line(g2, 2.5, 8.5, 6.2, 12.2, 13.5, 4);
        }
        g2.dispose();
    }

    private static void line(Graphics2D g, double... p) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(p[0], p[1]);
        for (int i = 2; i < p.length; i += 2) path.lineTo(p[i], p[i + 1]);
        g.draw(path);
    }
}
