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
import it.maxdev.cncbridge.core.GrblController;
import it.maxdev.cncbridge.core.JobSpec;
import it.maxdev.cncbridge.core.Json;
import it.maxdev.cncbridge.core.SerialPorts;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Riceve i comandi di MiniPcbEditor e li passa al {@link GrblController} locale.
 * <p>
 * I comandi estemporanei hanno due risposte: accettato/rifiutato subito, completato/non riuscito a macchina ferma.
 * I job arrivano interi e vengono eseguiti qui: la caduta della rete non li interrompe.
 */
public final class BridgeServer {

    public interface Listener {
        /** Chiamato da thread interni a ogni variazione di server o client. */
        void onNetwork(String text, boolean error);
    }

    private static final int  MAX_CLIENTS = 8;
    private static final long REPLY_TIMEOUT_MS = 120_000;
    /** Ammessi anche a chi guarda soltanto: chiunque sorvegli deve poter fermare la macchina. */
    private static final Set<String> SAFETY = Set.of("pause", "stop", "reset", "jogStop");
    /** Comandi di cui si attende la fine del movimento prima di dire "completato". */
    private static final Set<String> TRACKED = Set.of("jogStep", "zero", "probe", "raiseZ", "goToZero", "command");
    private static final Set<Integer> OVERRIDES = Set.of(0x90, 0x91, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x99, 0x9A, 0x9B, 0x9C, 0x9D);

    private static final class Client {
        final String nonce = BridgeProtocol.newNonce();
        final long since = System.currentTimeMillis();
        BridgeConnection conn;
        String id = "", name = "";
        boolean authenticated, control;
        int lastCommand;
    }

    private record Pending(Client client, int id, String op, int errors, long since) {}

    private final GrblController grbl;
    private final BridgeSettings settings;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final List<Client>  clients = new CopyOnWriteArrayList<>();   // un invio può chiudere un client durante l'iterazione
    private final List<Pending> pending = new CopyOnWriteArrayList<>();
    private final List<String>  lines = new ArrayList<>();
    private int      linesFrom;
    private String   linkDetail = "";
    private Client   jogOwner;
    private long     jogKeep, lastState, blockedUntil;
    private int      failures;
    private ServerSocket server;
    private ScheduledExecutorService timer;

    public BridgeServer(GrblController grbl, BridgeSettings settings) {
        this.grbl = grbl; this.settings = settings;
        grbl.addListener(new MachineEvents());
    }

    public void addListener(Listener l) { listeners.add(l); }

    private void notifyNetwork(String text, boolean error) { for (Listener l : listeners) l.onNetwork(text, error); }

    // ===== Avvio =====

    public synchronized void start() throws IOException {
        if (server != null) return;
        ServerSocket s = new ServerSocket(settings.netPort);
        server = s;
        Thread t = new Thread(() -> acceptLoop(s), "bridge-accept");
        t.setDaemon(true);
        t.start();
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread x = new Thread(r, "bridge-tick");
            x.setDaemon(true);
            return x;
        });
        timer.scheduleWithFixedDelay(() -> { try { tick(); } catch (RuntimeException ex) { ex.printStackTrace(); } },
                20, 20, TimeUnit.MILLISECONDS);
        notifyNetwork(CncText.get("srv.listening", String.valueOf(s.getLocalPort())), false);
    }

    public synchronized boolean isListening() { return server != null; }
    public synchronized int port() { return server == null ? settings.netPort : server.getLocalPort(); }

    public void stop() {
        List<Client> all;
        synchronized (this) {
            if (server == null) return;
            timer.shutdown();
            try { server.close(); } catch (IOException ignored) { /* si sta chiudendo */ }
            server = null;
            all = new ArrayList<>(clients);
        }
        for (Client c : all) c.conn.close(CncText.get("srv.stopped"));
        notifyNetwork(CncText.get("srv.stopped"), true);
    }

    /** Scollega tutti, per esempio dopo aver cambiato il codice di accesso. */
    public void dropAll(String reason) {
        List<Client> all;
        synchronized (this) { all = new ArrayList<>(clients); }
        for (Client c : all) c.conn.close(reason);
    }

    /** Editor collegati, con quello al comando per primo. */
    public synchronized List<String> clientNames() {
        List<String> out = new ArrayList<>();
        for (Client c : clients) if (c.authenticated)
            out.add(c.control ? 0 : out.size(), c.name + " (" + c.conn.peer() + ") - " + CncText.get(c.control ? "role.control" : "role.viewer"));
        return out;
    }

    /** Apre la porta USB configurata. Bloccante: da un thread proprio. */
    public void connectCnc() throws IOException {
        if (settings.serialPort.isEmpty()) throw new IOException(CncText.get("err.noPort"));
        grbl.connect(SerialPorts.create(settings.serialPort, settings.baud));
    }

    /** Da chiamare quando cambia chi deve confermare l'avvio. */
    public synchronized void rolesChanged() {
        for (Client c : clients) if (c.authenticated) c.conn.send(role(c));
    }

    private void acceptLoop(ServerSocket s) {
        while (!s.isClosed()) {
            try { accept(s.accept()); }
            catch (IOException ex) { if (!s.isClosed()) System.err.println("accept: " + ex.getMessage()); }
        }
    }

    private void accept(Socket socket) throws IOException {
        Client c = new Client();
        c.conn = new BridgeConnection(socket, new BridgeConnection.Handler() {
            @Override public void onMessage(BridgeConnection x, Map<String, Object> m) { receive(c, m); }
            @Override public void onClosed(BridgeConnection x, String reason)          { closed(c, reason); }
        }, 4096);
        synchronized (this) {
            if (clients.size() >= MAX_CLIENTS) { socket.close(); return; }
            clients.add(c);
        }
        c.conn.start();
        c.conn.send(Json.obj("t", "hello", "version", BridgeProtocol.VERSION, "nonce", c.nonce));
    }

    private void closed(Client c, String reason) {
        Client promoted = null;
        synchronized (this) {
            if (!clients.remove(c)) return;
            pending.removeIf(p -> p.client == c);
            if (jogOwner == c) { jogOwner = null; grbl.jogStop(); }
            if (c.control) for (Client x : clients) if (x.authenticated) { promoted = x; break; }
            if (promoted != null) { promoted.control = true; promoted.conn.send(role(promoted)); }
        }
        if (c.authenticated) notifyNetwork(CncText.get("srv.left", c.name, reason), !reason.isEmpty());
    }

    // ===== Messaggi =====

    private void receive(Client c, Map<String, Object> m) {
        String t = Json.str(m, "t", "");
        if (!c.authenticated) {
            if (t.equals("auth")) authenticate(c, m); else c.conn.close("");
            return;
        }
        if (t.equals("cmd")) execute(c, m);
    }

    private void authenticate(Client c, Map<String, Object> m) {
        Client old = null;
        synchronized (this) {
            c.id = Json.str(m, "client", "");
            c.name = Json.str(m, "name", "?").replaceAll("\\p{Cntrl}", "");
            if (c.name.length() > 40) c.name = c.name.substring(0, 40);
            long now = System.currentTimeMillis();
            boolean blocked = now < blockedUntil;
            if (blocked || !BridgeProtocol.same(BridgeProtocol.proof(settings.token, c.nonce, c.id), Json.str(m, "proof", ""))) {
                if (!blocked && ++failures >= 5) { failures = 0; blockedUntil = now + 30_000; }
                c.conn.send(Json.obj("t", "denied", "reason", CncText.get(blocked ? "srv.blocked" : "srv.denied")));
                c.conn.closeAfterSending();
                notifyNetwork(CncText.get("srv.rejected", c.conn.peer()), true);
                return;
            }
            failures = 0;
            // Lo stesso editor che torna dopo una caduta di rete riprende il suo posto
            for (Client x : clients) if (x != c && x.authenticated && x.id.equals(c.id)) old = x;
            boolean free = true;
            for (Client x : clients) if (x != old && x.control) free = false;
            if (old != null) old.control = false;
            c.authenticated = true;
            c.control = free;
            c.conn.trust();
            Map<String, Object> welcome = role(c);
            welcome.put("t", "welcome");
            welcome.put("name", BridgeSettings.computerName());
            c.conn.send(welcome);
            c.conn.send(Json.obj("t", "settings", "values", BridgeProtocol.encode(grbl.settings())));
            c.conn.send(jobMessage(grbl.job()));
            Map<String, Object> state = state(c);
            state.put("first", true);
            c.conn.send(state);
        }
        if (old != null) old.conn.close("");
        notifyNetwork(CncText.get("srv.joined", c.name, c.conn.peer()), false);
    }

    private Map<String, Object> role(Client c) {
        return Json.obj("t", "role", "control", c.control, "confirm", settings.confirmHere);
    }

    private void execute(Client c, Map<String, Object> m) {
        String op = Json.str(m, "op", "");
        int id = Json.integer(m, "id", 0);
        if (op.equals("jogKeep")) {
            synchronized (this) { if (jogOwner == c) jogKeep = System.currentTimeMillis(); }
            return;
        }
        synchronized (this) {
            int errors = grbl.commandErrors();
            try {
                if (!c.control && !SAFETY.contains(op)) throw new IOException(CncText.get("err.viewer"));
                run(c, op, m);
                reply(c, id, op, m, "accepted", "");
                if (TRACKED.contains(op)) pending.add(new Pending(c, id, op, errors, System.currentTimeMillis()));
            } catch (IOException ex) {
                reply(c, id, op, m, "rejected", ex.getMessage());
            } finally {
                c.lastCommand = id;
            }
            c.conn.send(state(c));
        }
    }

    private void run(Client c, String op, Map<String, Object> m) throws IOException {
        switch (op) {
            case "jogStep"  -> grbl.jogStep(num(m, "dx"), num(m, "dy"), num(m, "dz"), feed(m));     // anche in coda a un jog
            case "jogStart" -> {
                grbl.jogStart(num(m, "dx"), num(m, "dy"), num(m, "dz"), feed(m));
                jogOwner = c;
                jogKeep = System.currentTimeMillis();
            }
            case "jogStop"  -> { jogOwner = null; grbl.jogStop(); }
            case "zero"     -> {
                String axes = Json.str(m, "axes", "");
                if (!axes.matches("X?Y?Z?") || axes.isEmpty()) throw new IOException(CncText.get("err.badCommand"));
                grbl.requireIdle();
                grbl.zero(axes, Json.str(m, "zeroFor", ""));     // assente con un editor vecchio: Z andrà rifatto qui
            }
            case "probe"    -> grbl.probeZ(num(m, "max"), num(m, "plate"), Json.str(m, "zeroFor", ""));
            case "raiseZ"   -> grbl.raiseZ(num(m, "z"));
            case "goToZero" -> grbl.goToZero(num(m, "z"));
            case "command"  -> grbl.command(Json.str(m, "line", ""));
            case "realtime" -> {
                int b = Json.integer(m, "byte", 0);
                if (!OVERRIDES.contains(b)) throw new IOException(CncText.get("err.badCommand"));
                grbl.realtime(b);
            }
            case "loadJob"  -> {
                JobSpec spec = BridgeProtocol.decodeSpec(m);
                if (!BridgeProtocol.digest(spec).equals(Json.str(m, "sha256", ""))) throw new IOException(CncText.get("err.jobDamaged"));
                grbl.loadJob(spec);
            }
            case "continueJob" -> {
                if (settings.confirmHere) throw new IOException(CncText.get("err.confirmHere"));
                grbl.continueJob();
            }
            case "pause"  -> grbl.pause();
            case "resume" -> grbl.resume();
            case "stop"   -> grbl.stop(CncText.get("job.remoteStop", c.name));
            case "reset"  -> grbl.emergencyReset();
            case "connectCnc" -> {
                if (grbl.link() != CncMachine.Link.DISCONNECTED) return;
                Thread t = new Thread(() -> {
                    try { connectCnc(); } catch (IOException ex) { linkFailed(ex.getMessage()); }
                }, "cnc-connect");
                t.setDaemon(true);
                t.start();
            }
            default -> throw new IOException(CncText.get("err.badCommand"));
        }
    }

    /** Apertura della porta USB non riuscita: lo si dice anche agli editor. */
    public void linkFailed(String reason) {
        synchronized (this) { linkDetail = reason; broadcastState(); }
        notifyNetwork(reason, true);
    }

    private static double num(Map<String, Object> m, String k) throws IOException {
        double v = Json.dbl(m, k, 0);
        if (!Double.isFinite(v) || Math.abs(v) > 2000) throw new IOException(CncText.get("err.badCommand"));
        return v;
    }

    private static double feed(Map<String, Object> m) throws IOException {
        double v = Json.dbl(m, "feed", 0);
        if (!(v > 0) || v > 20000) throw new IOException(CncText.get("err.badCommand"));
        return v;
    }

    private void reply(Client c, int id, String op, Map<String, Object> m, String result, String message) {
        Map<String, Object> r = Json.obj("t", "reply", "id", id, "op", op, "result", result, "message", message);
        if (op.equals("loadJob") && m != null) r.put("jobId", Json.str(m, "jobId", ""));
        c.conn.send(r);
    }

    // ===== Stato verso gli editor =====

    private Map<String, Object> state(Client c) {
        CncMachine.Status s = grbl.status();
        return Json.obj("t", "state", "link", grbl.link().name(), "detail", linkDetail, "version", grbl.version(),
                "ready", grbl.isSettled(), "ack", c.lastCommand, "status", s == null ? null : BridgeProtocol.encode(s));
    }

    private void broadcastState() {
        lastState = System.currentTimeMillis();
        for (Client c : clients) if (c.authenticated) c.conn.send(state(c));
    }

    private void broadcast(Map<String, Object> m) { for (Client c : clients) if (c.authenticated) c.conn.send(m); }

    private static Map<String, Object> jobMessage(CncMachine.Job j) {
        Map<String, Object> m = BridgeProtocol.encode(j);
        m.put("t", "job");
        return m;
    }

    private final class MachineEvents implements CncMachine.Listener {
        // Il controller chiama tenendo il proprio monitor: qui si accoda soltanto, il lavoro lo fa tick()
        @Override public void onLink(CncMachine.Link link, String detail) { post(() -> { linkDetail = link == CncMachine.Link.CONNECTED ? "" : detail; broadcastState(); }); }
        @Override public void onStatus(CncMachine.Status status)    { post(BridgeServer.this::broadcastState); }
        @Override public void onConsole(String text, boolean sent)  { post(() -> broadcast(Json.obj("t", "console", "text", text, "sent", sent))); }
        @Override public void onSettings(Map<Integer, Double> g)    { post(() -> broadcast(Json.obj("t", "settings", "values", BridgeProtocol.encode(g)))); }
        @Override public void onJob(CncMachine.Job job)             { post(() -> { flushLines(); latestJob = job; if (job.state() != CncMachine.JobState.RUNNING) flushJob(); }); }
        @Override public void onJobLine(int number, String text)    { post(() -> { if (lines.isEmpty()) linesFrom = number; lines.add(text); }); }
    }

    private final java.util.concurrent.ConcurrentLinkedQueue<Runnable> events = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private CncMachine.Job latestJob;
    private long lastProgress;

    private void post(Runnable r) { events.add(r); }

    private void flushLines() {
        if (lines.isEmpty()) return;
        broadcast(Json.obj("t", "lines", "from", linesFrom, "lines", new ArrayList<Object>(lines)));
        lines.clear();
    }

    private void flushJob() {
        if (latestJob == null) return;
        broadcast(jobMessage(latestJob));
        latestJob = null;
    }

    private void tick() {
        List<Client> silent = new ArrayList<>();
        synchronized (this) {
            long now = System.currentTimeMillis();
            for (Runnable r; (r = events.poll()) != null; ) r.run();
            // L'avanzamento cambia a ogni riga: agli editor basta dieci volte al secondo
            if (now - lastProgress >= 100) { lastProgress = now; flushLines(); flushJob(); }
            if (jogOwner != null && now - jogKeep > BridgeProtocol.JOG_LIMIT_MS) { jogOwner = null; grbl.jogStop(); }
            if (now - lastState > BridgeProtocol.PING_MS) broadcastState();
            completePending(now);
            for (Client c : clients)
                if (c.conn.silence() > BridgeProtocol.SILENCE_MS || !c.authenticated && now - c.since > BridgeProtocol.SILENCE_MS) silent.add(c);
        }
        for (Client c : silent) c.conn.close(CncText.get("net.silence"));
    }

    private void completePending(long now) {
        if (pending.isEmpty()) return;
        CncMachine.Status s = grbl.status();
        boolean off = grbl.link() != CncMachine.Link.CONNECTED, settled = grbl.isSettled();
        // Un istante di margine: "$X" è inviato proprio in stato di allarme
        boolean alarm = s != null && s.is("Alarm");
        for (Pending p : pending) {
            long age = now - p.since;
            if (!off && !settled && !(alarm && age > 800) && age < REPLY_TIMEOUT_MS) continue;
            String problem = off ? CncText.get("err.notConnected")
                    : grbl.commandErrors() != p.errors ? grbl.lastError()
                    : settled ? null
                    : alarm ? CncText.get("job.alarm", "") : CncMachine.notReady(s);
            pending.remove(p);
            reply(p.client, p.id, p.op, null, problem == null ? "done" : "failed", problem == null ? "" : problem);
        }
    }
}
