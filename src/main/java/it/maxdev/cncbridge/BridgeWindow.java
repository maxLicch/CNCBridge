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
import it.maxdev.cncbridge.core.CncMachine;
import it.maxdev.cncbridge.core.CncText;
import it.maxdev.cncbridge.core.GrblController;
import it.maxdev.cncbridge.core.MessageBar;
import it.maxdev.cncbridge.core.SerialPorts;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;

/**
 * Finestra di supervisione accanto alla macchina: mostra cosa viene inviato alla CNC e l'avanzamento, e dà il via a
 * ogni fase dopo il cambio punta.
 */
public final class BridgeWindow extends JFrame {

    private static final Color OK = new Color(40, 130, 80), BUSY = new Color(100, 110, 125), RUN = new Color(30, 105, 190),
            WAIT = new Color(200, 120, 0), BAD = new Color(190, 40, 40);

    private final BridgeSettings settings;
    private final GrblController grbl = new GrblController();
    private final BridgeServer   server;

    private final JLabel lblState = new JLabel("", SwingConstants.CENTER);
    // Rete
    private final JTextArea lblNet = new JTextArea(), txtClients = new JTextArea(2, 20);
    private final JTextField txtToken = new JTextField(), txtPrimary = new JTextField();
    private final JTextArea  txtSecondary = new JTextArea();
    private final JButton    btnSaveToken = icon(SmallIcon.SAVE, "tip.saveToken");
    private final JSpinner spnPort;
    private final JCheckBox chkConfirm = new JCheckBox(CncText.get("chk.confirm"));
    // CNC
    private final JComboBox<Object> cmbPort = new JComboBox<>();
    private final JComboBox<Integer> cmbBaud = new JComboBox<>(new Integer[]{115200, 250000, 57600, 38400, 9600});
    private final JButton btnConnect = new JButton(), btnRefresh = new JButton("⟳");
    private final JCheckBox chkAuto = new JCheckBox(CncText.get("chk.auto"));
    private final JTextArea lblCnc = new JTextArea();
    private boolean opening, fillingPorts, usbFound, portPresent;
    // Posizione e jog
    private final JLabel[] work = new JLabel[3];
    private final JLabel lblFeed = new JLabel(" ");
    private final List<JComponent> idleOnly = new ArrayList<>(), jogOnly = new ArrayList<>();
    // Job
    private final JLabel lblJob = new JLabel(), lblPhase = new JLabel(" "), lblPercent = new JLabel("", SwingConstants.RIGHT), lblLine = new JLabel(" ");
    private final JProgressBar bar = new JProgressBar(0, 100);
    private final JMenuItem itemAbout = new JMenuItem(CncText.get("menuItem.about"));
    private final JButton btnGo = new JButton(CncText.get("btn.go")), btnPause = new JButton(CncText.get("btn.pause")),
            btnStop = new JButton(CncText.get("btn.stop")), btnReset = new JButton(CncText.get("btn.reset"));
    private final JTextArea log = new JTextArea();
    private final MessageBar messages = new MessageBar();
    private final StringBuffer logQueue = new StringBuffer();
    private volatile String lastLine = " ";

    public BridgeWindow(BridgeSettings settings) {
        super("CNCBridge");
        this.settings = settings;
        this.server = new BridgeServer(grbl, settings);
        spnPort = new JSpinner(new SpinnerNumberModel(settings.netPort, 1, 65535, 1));
        spnPort.setEditor(new JSpinner.NumberEditor(spnPort, "0"));
        settings.onError = text -> queue("✖ " + text);
        build();
        grbl.addListener(new Events());
        server.addListener((text, error) -> {
            queue((error ? "✖ " : "● ") + text);
            SwingUtilities.invokeLater(() -> {
                if (error) messages.error(text); else messages.info(text);
                showNetwork(error && !server.isListening() ? text : null);
            });
        });
        new Timer(100, e -> flush()).start();
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        AppIcons.install(this);
        addWindowListener(new WindowAdapter() { @Override public void windowClosing(WindowEvent e) { exit(); } });
        setMinimumSize(new Dimension(940, 560));
        restoreBounds();
        refreshAddresses();
        new Timer(10_000, e -> refreshAddresses()).start();      // l'indirizzo può cambiare a programma aperto
        showLink("");
        showJob(grbl.job());
        showNetwork(null);
    }

    /** Riprende posizione e dimensioni salvate, se la finestra cade ancora dentro uno schermo. */
    private void restoreBounds() {
        Rectangle b = new Rectangle(settings.winX, settings.winY, settings.winW, settings.winH);
        boolean visible = false;
        for (GraphicsDevice d : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            Rectangle i = d.getDefaultConfiguration().getBounds().intersection(b);
            visible |= i.width > 200 && i.height > 100;
        }
        if (settings.winW > 0 && visible) setBounds(b);
        else { setSize(1180, 780); setLocationRelativeTo(null); }
        if (settings.winMax) setExtendedState(MAXIMIZED_BOTH);
    }

    private void storeBounds() {
        settings.winMax = (getExtendedState() & MAXIMIZED_BOTH) == MAXIMIZED_BOTH;
        if (!settings.winMax && (getExtendedState() & ICONIFIED) == 0) {
            settings.winX = getX(); settings.winY = getY(); settings.winW = getWidth(); settings.winH = getHeight();
        }
    }

    public BridgeServer   server()     { return server; }
    public GrblController controller() { return grbl; }

    /** Avvia il server e, se previsto, collega la CNC. */
    public void begin() {
        settings.save();
        queue("● " + CncText.get("cfg.file", settings.file().toString()));
        listen();
        if (settings.autoConnect && !settings.serialPort.isEmpty()) {
            if (portPresent) connect();
            else queue("● " + CncText.get("auto.skipped", settings.serialPort));
        }
    }

    private void listen() {
        try { server.start(); }
        catch (IOException ex) {
            String t = CncText.get("srv.failed", String.valueOf(settings.netPort));
            queue("✖ " + t);
            showNetwork(t);
        }
    }

    private void exit() {
        CncMachine.Job j = grbl.job();
        if (j.active()) {
            problem(CncText.get("dlg.running"));
            return;
        }
        if (j.waiting() && !confirm(CncText.get("dlg.waiting"))) return;
        server.stop();
        grbl.disconnect();
        storeBounds();
        settings.save();
        System.exit(0);
    }

    // ===== Costruzione =====

    /**
     * La scelta vale dal prossimo avvio: davanti alla macchina non devono comparire testi in lingue miste.
     * L'avviso va nella barra dei messaggi, perché una finestra modale bloccherebbe Stop e RESET.
     */
    private JMenuBar menuBar() {
        JMenu menu = new JMenu(CncText.get("menu.language"));
        ButtonGroup group = new ButtonGroup();
        for (String code : CncText.LANGUAGES) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(CncText.get("language." + code), code.equals(settings.language));
            item.addActionListener(e -> {
                if (code.equals(settings.language)) return;
                settings.language = code;
                settings.save();
                String text = CncText.getIn(code, "lang.restart");
                queue("● " + text);
                messages.info(text);
            });
            group.add(item);
            menu.add(item);
        }
        JMenuBar bar = new JMenuBar();
        bar.add(menu);
        JMenu help = new JMenu(CncText.get("menu.help"));
        itemAbout.addActionListener(e -> SplashWindow.showAbout(this));
        help.add(itemAbout);
        bar.add(help);
        return bar;
    }

    private void build() {
        setJMenuBar(menuBar());
        lblState.setOpaque(true);
        lblState.setFont(lblState.getFont().deriveFont(Font.BOLD, 20f));
        lblState.setBorder(new EmptyBorder(10, 10, 10, 10));
        add(lblState, BorderLayout.NORTH);

        JPanel left = new JPanel();
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setBorder(new EmptyBorder(6, 6, 6, 6));
        left.add(cncPanel()); left.add(networkPanel()); left.add(positionPanel());
        JPanel top = new FitWidth();
        top.add(left, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(top, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        scroll.setPreferredSize(new Dimension(390, 600));
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.WEST);
        add(jobPanel(), BorderLayout.CENTER);
        add(messages, BorderLayout.SOUTH);
    }

    /** Pannello che si adatta alla larghezza dello scorrimento invece di uscirne. */
    private static final class FitWidth extends JPanel implements Scrollable {
        FitWidth() { super(new BorderLayout()); }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d)  { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return 160; }
        @Override public boolean getScrollableTracksViewportWidth()  { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static JPanel section(String title, LayoutManager l) {
        JPanel p = new JPanel(l);
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder(title), new EmptyBorder(2, 6, 6, 6)));
        p.setAlignmentX(LEFT_ALIGNMENT);
        return p;
    }

    private static void row(JPanel p, int y, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y; c.anchor = GridBagConstraints.WEST; c.insets = new Insets(2, 2, 2, 8);
        p.add(new JLabel(label), c);
        c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL; c.insets = new Insets(2, 0, 2, 2);
        p.add(field, c);
    }

    private static void wide(JPanel p, int y, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y; c.gridwidth = 2; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL; c.insets = new Insets(3, 2, 3, 2);
        p.add(field, c);
    }

    private static void banner(JTextArea a) {
        a.setEditable(false); a.setLineWrap(true); a.setWrapStyleWord(true); a.setRows(2);
        a.setFont(a.getFont().deriveFont(Font.BOLD, 13f));
        a.setBorder(new EmptyBorder(5, 8, 5, 8));
        a.setForeground(Color.WHITE);
    }

    private static JButton small(String text, Runnable r) {
        JButton b = new JButton(text);
        b.setMargin(new Insets(5, 6, 5, 6));
        b.setFocusPainted(false);
        b.addActionListener(e -> r.run());
        return b;
    }

    private JPanel cncPanel() {
        JPanel p = section(CncText.get("sec.cnc"), new GridBagLayout());
        JPanel ports = new JPanel(new BorderLayout(4, 0));
        cmbPort.setPreferredSize(new Dimension(170, 30));
        btnRefresh.setMargin(new Insets(4, 6, 4, 6));
        btnRefresh.addActionListener(e -> refreshPorts());
        ports.add(cmbPort, BorderLayout.CENTER); ports.add(btnRefresh, BorderLayout.EAST);
        row(p, 0, CncText.get("lbl.port"), ports);
        cmbBaud.setSelectedItem(settings.baud);
        cmbBaud.addActionListener(e -> { settings.baud = (Integer) cmbBaud.getSelectedItem(); settings.save(); });
        cmbPort.addActionListener(e -> {
            // Solo le scelte dell'utente: se la CNC è spenta, l'elenco senza la sua porta non deve farla dimenticare
            if (fillingPorts || !(cmbPort.getSelectedItem() instanceof SerialPorts.Info i)) return;
            settings.serialPort = i.name();
            settings.save();
        });
        row(p, 1, CncText.get("lbl.baud"), cmbBaud);
        chkAuto.setSelected(settings.autoConnect);
        chkAuto.addActionListener(e -> { settings.autoConnect = chkAuto.isSelected(); settings.save(); });
        wide(p, 2, chkAuto);
        btnConnect.addActionListener(e -> toggle());
        wide(p, 3, btnConnect);
        banner(lblCnc);
        wide(p, 4, lblCnc);
        refreshPorts();
        return p;
    }

    private JPanel networkPanel() {
        JPanel p = section(CncText.get("sec.net"), new GridBagLayout());
        banner(lblNet);
        wide(p, 0, lblNet);
        txtPrimary.setEditable(false);
        txtPrimary.setFont(new Font(Font.MONOSPACED, Font.BOLD, 14));
        JButton copyAddress = icon(SmallIcon.COPY, "tip.copyAddress");
        copyAddress.addActionListener(e -> copy(txtPrimary.getText(), copyAddress));
        row(p, 1, CncText.get("lbl.primary"), withButtons(txtPrimary, copyAddress));
        txtSecondary.setEditable(false); txtSecondary.setLineWrap(true); txtSecondary.setWrapStyleWord(true);
        txtSecondary.setBackground(UIManager.getColor("TextField.inactiveBackground"));
        txtSecondary.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UIManager.getColor("Component.borderColor")), new EmptyBorder(3, 6, 3, 6)));
        row(p, 2, CncText.get("lbl.secondary"), txtSecondary);
        row(p, 3, CncText.get("lbl.netPort"), spnPort);
        spnPort.addChangeListener(e -> {
            if (grbl.job().active() || grbl.job().waiting()) return;
            settings.netPort = (Integer) spnPort.getValue();
            settings.save();
            server.stop();
            listen();
        });
        txtToken.setText(settings.token);
        txtToken.setFont(new Font(Font.MONOSPACED, Font.BOLD, 14));
        txtToken.setToolTipText(CncText.get("tip.token"));
        txtToken.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e)  { tokenEdited(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e)  { tokenEdited(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { tokenEdited(); }
        });
        txtToken.addActionListener(e -> saveToken(txtToken.getText(), false));
        txtToken.registerKeyboardAction(e -> txtToken.setText(settings.token),
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_FOCUSED);
        btnSaveToken.addActionListener(e -> saveToken(txtToken.getText(), false));
        JButton copyToken = icon(SmallIcon.COPY, "tip.copyToken"), newToken = icon(SmallIcon.NEW, "tip.newToken");
        // Si copia il codice in vigore, non una modifica ancora da salvare
        copyToken.addActionListener(e -> copy(settings.token, copyToken));
        newToken.addActionListener(e -> { if (confirm(CncText.get("dlg.generate"))) saveToken(BridgeProtocol.newToken(), true); });
        row(p, 4, CncText.get("lbl.token"), withButtons(txtToken, btnSaveToken, copyToken, newToken));
        tokenEdited();
        txtClients.setEditable(false); txtClients.setLineWrap(true);
        row(p, 5, CncText.get("lbl.clients"), txtClients);
        chkConfirm.setSelected(settings.confirmHere);
        chkConfirm.setToolTipText(CncText.get("tip.confirm"));
        chkConfirm.addActionListener(e -> {
            settings.confirmHere = chkConfirm.isSelected();
            settings.save();
            server.rolesChanged();
        });
        wide(p, 6, chkConfirm);
        return p;
    }

    private static JButton icon(SmallIcon icon, String tip) {
        JButton b = new JButton(icon);
        b.setToolTipText(CncText.get(tip));
        b.getAccessibleContext().setAccessibleName(CncText.get(tip));
        b.setMargin(new Insets(3, 3, 3, 3));
        b.putClientProperty("JButton.buttonType", "toolBarButton");
        b.setFocusPainted(false);
        return b;
    }

    private static JPanel withButtons(JComponent field, JButton... buttons) {
        JPanel right = new JPanel();
        right.setLayout(new BoxLayout(right, BoxLayout.X_AXIS));
        for (JButton b : buttons) right.add(b);
        JPanel p = new JPanel(new BorderLayout(3, 0));
        p.add(field, BorderLayout.CENTER);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    /** Copia negli appunti; il segno di spunta per un attimo conferma l'avvenuta copia. */
    private void copy(String text, JButton button) {
        try { SystemClipboard.write(text); }
        catch (IllegalStateException ex) {              // appunti occupati da un altro programma
            queue("✖ " + CncText.get("copy.failed"));
            return;
        }
        button.setIcon(SmallIcon.DONE);
        Timer back = new Timer(1200, e -> button.setIcon(SmallIcon.COPY));
        back.setRepeats(false);
        back.start();
    }

    private void tokenEdited() {
        boolean changed = !txtToken.getText().trim().equals(settings.token);
        btnSaveToken.setEnabled(changed);
        txtToken.putClientProperty("JComponent.outline", changed ? "warning" : null);
    }

    /** Rende effettivo il nuovo codice: chi è collegato con il vecchio viene scollegato. */
    private void saveToken(String text, boolean confirmed) {
        String token = text.trim();
        if (token.equals(settings.token)) { txtToken.setText(token); return; }
        if (!token.matches("[A-Za-z0-9-]{8,40}")) {
            problem(CncText.get("err.token"));
            return;
        }
        if (!confirmed && !server.clientNames().isEmpty() && !confirm(CncText.get("dlg.newToken"))) return;
        settings.token = token;
        settings.save();
        txtToken.setText(token);
        tokenEdited();
        server.dropAll(CncText.get("srv.tokenChanged"));
        queue("● " + CncText.get("srv.tokenChanged"));
    }

    private void refreshAddresses() {
        Thread t = new Thread(() -> {                   // la ricerca può durare: fuori dall'EDT
            LocalAddresses a = LocalAddresses.find();
            SwingUtilities.invokeLater(() -> {
                String others = String.join(", ", a.secondary());
                if (!txtPrimary.getText().equals(a.primary())) txtPrimary.setText(a.primary());
                if (!txtSecondary.getText().equals(others)) { txtSecondary.setText(others); revalidate(); }
            });
        }, "addresses");
        t.setDaemon(true);
        t.start();
    }

    private JPanel positionPanel() {
        JPanel p = section(CncText.get("sec.position"), new BorderLayout(0, 6));
        JPanel dro = new JPanel(new GridLayout(3, 3, 6, 2));
        String[] axes = {"X", "Y", "Z"};
        for (int i = 0; i < 3; i++) {
            String a = axes[i];
            JLabel n = new JLabel(a);
            n.setFont(n.getFont().deriveFont(Font.BOLD, 17f));
            work[i] = new JLabel("-", SwingConstants.RIGHT);
            work[i].setFont(new Font(Font.MONOSPACED, Font.BOLD, 19));
            JButton z = small(a + "=0", () -> run(() -> grbl.zero(a)));
            idleOnly.add(z);
            dro.add(n); dro.add(work[i]); dro.add(z);
        }
        JPanel north = new JPanel(new BorderLayout(0, 4));
        north.add(dro, BorderLayout.CENTER); north.add(lblFeed, BorderLayout.SOUTH);
        p.add(north, BorderLayout.NORTH);

        JPanel jog = new JPanel(new BorderLayout(0, 4));
        JPanel steps = new JPanel(new GridLayout(1, 4, 4, 0));
        ButtonGroup g = new ButtonGroup();
        for (double v : new double[]{0.01, 0.1, 1, 10}) {
            JToggleButton b = new JToggleButton(String.valueOf(v).replaceAll("\\.0$", "") + " mm", v == settings.jogStep);
            b.setFocusPainted(false);
            b.setMargin(new Insets(4, 2, 4, 2));
            b.addActionListener(e -> { settings.jogStep = v; settings.save(); });
            g.add(b); steps.add(b);
        }
        jog.add(steps, BorderLayout.NORTH);
        JPanel pad = new JPanel(new GridLayout(2, 4, 4, 4));
        pad.add(jog("X−", -1, 0, 0)); pad.add(jog("X+", 1, 0, 0)); pad.add(jog("Y−", 0, -1, 0)); pad.add(jog("Y+", 0, 1, 0));
        pad.add(jog("Z−", 0, 0, -1)); pad.add(jog("Z+", 0, 0, 1));
        JButton up = small(CncText.get("btn.raiseZ"), () -> run(() -> grbl.raiseZ(settings.safeZ)));
        JButton home = small("X0 Y0", () -> run(() -> grbl.goToZero(settings.safeZ)));
        idleOnly.add(up); idleOnly.add(home);
        pad.add(up); pad.add(home);
        jog.add(pad, BorderLayout.CENTER);
        JPanel feeds = new JPanel(new GridBagLayout());
        row(feeds, 0, CncText.get("lbl.jogXy"), number(settings.jogFeedXy, 1, 20000, 50, v -> settings.jogFeedXy = v));
        row(feeds, 1, CncText.get("lbl.jogZ"), number(settings.jogFeedZ, 1, 5000, 10, v -> settings.jogFeedZ = v));
        row(feeds, 2, CncText.get("lbl.safeZ"), number(settings.safeZ, 0.1, 50, 0.5, v -> settings.safeZ = v));
        jog.add(feeds, BorderLayout.SOUTH);
        p.add(jog, BorderLayout.CENTER);
        JButton unlock = small(CncText.get("btn.unlock"), () -> run(() -> grbl.command("$X")));
        p.add(unlock, BorderLayout.SOUTH);
        return p;
    }

    private JSpinner number(double v, double min, double max, double step, DoubleConsumer set) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(Math.max(min, Math.min(max, v)), min, max, step));
        s.setEditor(new JSpinner.NumberEditor(s, "0.###"));
        s.addChangeListener(e -> { set.accept(((Number) s.getValue()).doubleValue()); settings.save(); });
        return s;
    }

    private JButton jog(String text, int dx, int dy, int dz) {
        JButton b = small(text, () -> run(() ->
                grbl.jogStep(dx * settings.jogStep, dy * settings.jogStep, dz * settings.jogStep, dz != 0 ? settings.jogFeedZ : settings.jogFeedXy)));
        b.setFont(b.getFont().deriveFont(Font.BOLD, 14f));
        jogOnly.add(b);
        return b;
    }

    private JPanel jobPanel() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBorder(new EmptyBorder(8, 4, 10, 10));
        JPanel head = new JPanel(new BorderLayout(8, 4));
        lblJob.setFont(lblJob.getFont().deriveFont(Font.BOLD, 20f));
        lblPercent.setFont(lblPercent.getFont().deriveFont(Font.BOLD, 34f));
        lblPhase.setFont(lblPhase.getFont().deriveFont(15f));
        JPanel names = new JPanel(new GridLayout(2, 1));
        names.add(lblJob); names.add(lblPhase);
        head.add(names, BorderLayout.CENTER);
        head.add(lblPercent, BorderLayout.EAST);
        bar.setPreferredSize(new Dimension(200, 18));
        JPanel under = new JPanel(new BorderLayout(0, 4));
        under.add(bar, BorderLayout.NORTH);
        lblLine.setFont(new Font(Font.MONOSPACED, Font.BOLD, 16));
        under.add(lblLine, BorderLayout.SOUTH);
        head.add(under, BorderLayout.SOUTH);
        p.add(head, BorderLayout.NORTH);

        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        JScrollPane sp = new JScrollPane(log);
        sp.setBorder(BorderFactory.createTitledBorder(CncText.get("sec.log")));
        p.add(sp, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new GridLayout(1, 4, 8, 0));
        btnGo.addActionListener(e -> go());
        btnPause.addActionListener(e -> {
            CncMachine.Status s = grbl.status();
            if (s != null && s.is("Hold")) grbl.resume(); else grbl.pause();
        });
        btnStop.addActionListener(e -> grbl.stop(CncText.get("job.localStop")));
        btnReset.addActionListener(e -> grbl.emergencyReset());
        btnStop.setToolTipText(CncText.get("tip.stop"));
        btnReset.setToolTipText(CncText.get("tip.reset"));
        btnGo.setBackground(OK); btnGo.setForeground(Color.WHITE);
        btnReset.setBackground(BAD); btnReset.setForeground(Color.WHITE);
        for (JButton b : new JButton[]{btnGo, btnPause, btnStop, btnReset}) {
            b.setFont(b.getFont().deriveFont(Font.BOLD, 16f));
            b.setPreferredSize(new Dimension(120, 54));
            b.setFocusPainted(false);
            buttons.add(b);
        }
        p.add(buttons, BorderLayout.SOUTH);
        return p;
    }

    // ===== Azioni =====

    private interface Action { void run() throws IOException; }

    private void problem(String text) { queue("✖ " + text); messages.error(text); }

    private void run(Action a) {
        try { a.run(); }
        catch (IOException ex) {
            problem(ex.getMessage());
        }
    }

    private boolean confirm(String text) {
        return JOptionPane.showConfirmDialog(this, text, getTitle(), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
    }

    /** Il via a una fase: la persona davanti alla macchina conferma punta e zero Z. */
    private void go() {
        CncMachine.Job j = grbl.job();
        if (!j.waiting()) return;
        if (!j.zeroZDone()) { problem(CncText.get("err.zeroZ", j.tool())); return; }
        String message = CncText.get("dlg.go", j.phaseName(), j.tool());
        if (j.done() == 0) message += "\n\n" + CncText.get("dlg.disclaimer");     // all'avvio del job, non a ogni cambio punta
        if (confirm(message)) run(grbl::continueJob);
    }

    private void refreshPorts() {
        fillingPorts = true;
        cmbPort.removeAllItems();
        boolean found = false;
        usbFound = false;
        for (SerialPorts.Info i : SerialPorts.list()) {
            cmbPort.addItem(i);
            usbFound |= i.usb();
            if (i.name().equals(settings.serialPort)) { cmbPort.setSelectedItem(i); found = true; }
        }
        portPresent = found;
        if (!found && !settings.serialPort.isEmpty()) {                       // porta salvata ma ora assente: resta scelta, e lo si vede
            SerialPorts.Info missing = new SerialPorts.Info(settings.serialPort, CncText.get("port.missing"), false);
            cmbPort.addItem(missing);
            cmbPort.setSelectedItem(missing);
        }
        fillingPorts = false;
    }

    private void toggle() {
        if (grbl.link() == CncMachine.Link.DISCONNECTED) {
            if (!(cmbPort.getSelectedItem() instanceof SerialPorts.Info i)) return;
            settings.serialPort = i.name();
            settings.baud = (Integer) cmbBaud.getSelectedItem();
            settings.save();
            connect();
        } else if (grbl.job().active()) {
            problem(CncText.get("dlg.running"));
        } else if (!grbl.job().waiting() || confirm(CncText.get("dlg.waiting"))) grbl.disconnect();
    }

    private void connect() {
        opening = true;
        showLink("");
        Thread t = new Thread(() -> {
            String err = "";
            try { server.connectCnc(); }
            catch (IOException ex) { err = ex.getMessage(); server.linkFailed(err); }
            String e = err;
            SwingUtilities.invokeLater(() -> { opening = false; showLink(e); });
        }, "cnc-connect");
        t.setDaemon(true);
        t.start();
    }

    // ===== Visualizzazione =====

    private final class Events implements CncMachine.Listener {
        @Override public void onLink(CncMachine.Link link, String detail) {
            queue((link == CncMachine.Link.DISCONNECTED && !detail.isEmpty() ? "✖ " : "● ") + "CNC: " + CncText.get("link." + link) + " " + detail);
            SwingUtilities.invokeLater(() -> {
                String t = "CNC: " + CncText.get("link." + link) + (detail.isEmpty() ? "" : ". " + detail);
                if (link == CncMachine.Link.CONNECTED) messages.ok(t);
                else if (link == CncMachine.Link.DISCONNECTED && !detail.isEmpty()) messages.error(t);
                else messages.info(t);
                showLink(detail);
            });
        }
        @Override public void onStatus(CncMachine.Status s)        { SwingUtilities.invokeLater(() -> showStatus(s)); }
        @Override public void onConsole(String text, boolean sent) {
            queue((sent ? "> " : "  ") + text);
            if (!sent && text.startsWith("ALARM")) SwingUtilities.invokeLater(() -> messages.error(CncText.get("job.alarm", text)));
        }
        @Override public void onReply(String text, boolean error) {
            SwingUtilities.invokeLater(() -> { if (error) messages.error(text); else messages.ok(text); });
        }
        @Override public void onJob(CncMachine.Job j)              { SwingUtilities.invokeLater(() -> showJob(j)); }
        @Override public void onJobLine(int number, String text) {
            queue("> N" + number + "  " + text);
            lastLine = CncText.get("job.line", String.valueOf(number), text);
        }
    }

    private void showNetwork(String failure) {
        List<String> names = server.clientNames();
        boolean on = server.isListening();
        lblNet.setText(failure != null ? failure : !on ? CncText.get("net.off")
                : names.isEmpty() ? CncText.get("net.waiting", String.valueOf(server.port())) : CncText.get("net.on", String.valueOf(names.size())));
        lblNet.setBackground(!on ? BAD : names.isEmpty() ? BUSY : OK);
        txtClients.setText(names.isEmpty() ? CncText.get("net.none") : String.join("\n", names));
    }

    private void showLink(String detail) {
        CncMachine.Link l = grbl.link();
        boolean off = l == CncMachine.Link.DISCONNECTED;
        btnConnect.setText(CncText.get(off ? "btn.connect" : "btn.disconnect"));
        btnConnect.setEnabled(!opening);
        cmbPort.setEnabled(off && !opening); cmbBaud.setEnabled(off && !opening); btnRefresh.setEnabled(off && !opening);
        if (l == CncMachine.Link.CONNECTED) { lblCnc.setText(CncText.get("cnc.on", settings.serialPort, grbl.version())); lblCnc.setBackground(OK); }
        else if (!off || opening)           { lblCnc.setText(CncText.get("cnc.opening", settings.serialPort)); lblCnc.setBackground(BUSY); }
        else if (!detail.isEmpty())         {
            lblCnc.setText(usbFound ? detail : detail + " " + CncText.get("port.noUsb"));
            lblCnc.setBackground(BAD);
        }
        else                                { lblCnc.setText(CncText.get("cnc.off")); lblCnc.setBackground(BUSY); }
        if (l != CncMachine.Link.CONNECTED) {
            for (JLabel w : work) w.setText("-");
            lblFeed.setText(" ");
        }
        showState();
    }

    private void showStatus(CncMachine.Status s) {
        if (grbl.link() != CncMachine.Link.CONNECTED) return;
        for (int i = 0; i < 3; i++) work[i].setText(String.format("%.3f", s.work()[i]));
        lblFeed.setText(CncText.get("info.live", String.valueOf(Math.round(s.feed())), String.valueOf(Math.round(s.rpm()))));
        showState();
    }

    private void showJob(CncMachine.Job j) {
        boolean none = j.state() == CncMachine.JobState.NONE;
        lblJob.setText(none ? CncText.get("job.none") : j.name() + " - " + CncText.get("job.state." + j.state()));
        String phase = none ? " " : (j.phases() > 1 ? CncText.get("job.phase", String.valueOf(j.phase() + 1), String.valueOf(j.phases())) + " " : "")
                + CncText.get("job.tool", j.tool());
        lblPhase.setText(j.state() == CncMachine.JobState.ABORTED ? j.detail() : phase);
        lblPercent.setText(none ? "" : j.percent() + "%");
        bar.setValue(j.percent());
        if (!j.active()) lastLine = " ";
        if (j.waiting()) { toFront(); }
        showState();
    }

    private void showState() {
        CncMachine.Status s = grbl.status();
        CncMachine.Job j = grbl.job();
        boolean on = grbl.link() == CncMachine.Link.CONNECTED && s != null;
        boolean idle = on && !j.active() && s.is("Idle");
        if (!on) banner(CncText.get("cnc.off"), BUSY);
        else if (j.waiting() && s.is("Idle")) banner(CncText.get(j.zeroZDone() ? "state.waiting" : "state.waitingZero", j.tool()), WAIT);
        else {
            String t = CncText.get("state." + s.state());
            banner(t.startsWith("!") ? s.state() : t, switch (s.state()) {
                case "Idle" -> OK; case "Run", "Jog", "Home" -> RUN; case "Hold", "Door" -> WAIT; case "Alarm" -> BAD; default -> BUSY;
            });
        }
        for (JComponent c : idleOnly) c.setEnabled(idle);
        for (JComponent c : jogOnly)  c.setEnabled(idle || on && !j.active() && s.is("Jog"));
        btnGo.setEnabled(idle && j.waiting());
        itemAbout.setEnabled(!j.active());                  // durante un job non deve coprire Stop e RESET
        if (j.active()) SplashWindow.closeAbout();
        btnPause.setEnabled(on && j.active());
        btnPause.setText(CncText.get(on && s.is("Hold") ? "btn.resume" : "btn.pause"));
        btnStop.setEnabled(on); btnReset.setEnabled(on);
        spnPort.setEnabled(!j.active() && !j.waiting());
    }

    private void banner(String text, Color c) { lblState.setText(text); lblState.setBackground(c); lblState.setForeground(Color.WHITE); }

    private void queue(String line) { logQueue.append(LocalTime.now().truncatedTo(ChronoUnit.SECONDS)).append("  ").append(line).append('\n'); }

    private void flush() {
        if (!lblLine.getText().equals(lastLine)) lblLine.setText(lastLine);
        String t;
        synchronized (logQueue) { t = logQueue.toString(); logQueue.setLength(0); }
        if (t.isEmpty()) return;
        log.append(t);
        if (log.getLineCount() > 3000) {
            try { log.replaceRange("", 0, log.getLineEndOffset(1000)); }
            catch (javax.swing.text.BadLocationException ignored) { /* il testo è appena stato misurato */ }
        }
        log.setCaretPosition(log.getDocument().getLength());
    }
}
