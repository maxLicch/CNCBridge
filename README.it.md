# CNCBridge

[English](README.md) | **Italiano**

Gira sul computer collegato via USB alla CNC (GRBL 1.1) ed esegue i comandi che MiniPcbEditor manda in rete.

![CNCBridge collegato al simulatore](docs/images/window.png)

## Scaricare solo il programma

**Non serve compilare e non serve Java.** Su Windows (x64):

1. Apri la pagina [Releases](https://github.com/maxLicch/CNCBridge/releases) e scarica `CNCBridge-0.4-beta-windows-x64.zip`.
2. Estrai **tutta la cartella**: il programma usa le DLL e la cartella `lib` che ha accanto.
3. Avvia `CNCBridge.exe`.

L'eseguibile è solo per Windows e non ha firma digitale: al primo avvio Windows può mostrare un avviso.

## ⚠️ Sicurezza

Questo è un software in versione beta e muove una macchina reale. Lo usi a tuo rischio.

- **Non lasciare mai la macchina incustodita**: una persona deve sorvegliare ogni lavorazione dall'inizio alla fine.
- I pulsanti Stop, Pausa e RESET del programma **non sostituiscono il pulsante fisico di emergenza**. Tienilo a portata di mano.
- **Azzera di nuovo Z dopo ogni cambio punta**: con uno zero sbagliato la quota "sicura" può trovarsi dentro il materiale.
- Controlla prima l'anteprima e prova il job con `SIMULATOR` o sopra il materiale.
- Usa occhiali protettivi, tieni mani, capelli e vestiti lontani dal mandrino e aspira la polvere: quella di FR4 contiene fibra di vetro.
- Testato principalmente con una fresa. Non è pensato per macchine laser.
- Usa il collegamento di rete solo in una rete locale fidata: il traffico non è cifrato.

## Tecnologia

Java 21, interfaccia Swing con [FlatLaf](https://www.formdev.com/flatlaf/), porta seriale con [jSerialComm](https://fazecast.github.io/jSerialComm/), protocollo GRBL 1.1, rete TCP con messaggi JSON. Compilazione con Maven, eseguibile Windows con GraalVM Native Image.

## Avvio

Richiede Java 21 e un ambiente grafico. In IntelliJ: apri la cartella e avvia `it.maxdev.cncbridge.CncBridge`.

```bash
mvn package
java -jar target/CNCBridge.jar
```

Su Linux l'utente deve poter usare la porta seriale: `sudo usermod -aG dialout $USER`, poi rientra nella sessione.

## Eseguibile per Windows

L'eseguibile è solo per Windows (x64). Per gli altri sistemi usa il JAR, come descritto sopra.

Con GraalVM 21 e Visual Studio 2022 (sviluppo desktop C++) lancia `crea-exe.cmd`, su Windows: `native-image` non crea
eseguibili per altri sistemi. Lo script compila, registra con l'agente ciò che serve, crea l'eseguibile e lo verifica.

Il risultato è `target/CNCBridge-windows.zip`: sul computer della CNC non serve Java, ma va copiata **tutta la cartella**,
perché `CNCBridge.exe` usa le DLL e la cartella `lib` che ha accanto.

`--profile` è il giro automatico usato dallo script: prova finestra, rete e un job sul simulatore, senza toccare porte USB.

## Uso

1. Scegli la porta USB e premi **Connect the CNC** (`SIMULATOR` per provare senza macchina).
2. In MiniPcbEditor, scheda Connessione, scegli la rete e inserisci indirizzo, porta e codice di accesso mostrati qui.
3. All'arrivo di un job monta la punta, azzera Z con il jog e premi **Start phase**.

La finestra mostra ogni riga inviata alla CNC, le risposte e la percentuale.

## Lingua

Inglese (predefinito), italiano o spagnolo, dal menu **Language**. La scelta è salvata (`language=en|it|es`) e vale dal
prossimo avvio. I testi sono in `messages.properties` (inglese), `messages_it.properties` e `messages_es.properties`.
Le risposte mandate a MiniPcbEditor sono nella lingua di CNCBridge: conviene scegliere la stessa nei due programmi.

## Comportamento

- **Comandi estemporanei** (jog, zero, sonda, console): eseguiti subito, con risposta *accettato* o *rifiutato* e poi
  *completato* o *non riuscito*.
- **Job**: arrivano interi, con controllo di integrità, e vengono eseguiti da qui. Se cade la rete proseguono.
- **Fasi**: una per punta. Fra una fase e l'altra la macchina è ferma e libera per jog e azzeramento.
- **Jog continuo**: si ferma se per 300 ms non arriva conferma che il pulsante è ancora premuto.
- **Più editor**: comanda il primo; gli altri guardano e possono mettere in pausa e fermare.
- **USB staccato, reset o riavvio**: il job è interrotto e non riprende da solo.

Lo Stop non sostituisce il pulsante di emergenza della macchina, e durante il lavoro una persona deve sorvegliare.

## Rete

TCP, porta 4210, un oggetto JSON per riga (vedi `BridgeProtocol`). Il codice di accesso non viaggia in rete, ma il
traffico **non è cifrato**: usalo solo in rete locale, senza aprire la porta sul router.

Il codice si può scrivere a mano (da 8 a 40 lettere, numeri o trattini; Invio salva, Esc annulla) o generare.
Cambiandolo, gli editor collegati vengono scollegati.

## Configurazione

Tutti i parametri sono in `~/.cncbridge/bridge.properties` e vengono salvati a ogni modifica: porta USB e velocità,
lingua, collegamento automatico, porta di rete, codice di accesso, conferma delle fasi, passo e velocità di jog, Z sicura.
Posizione e dimensioni della finestra si salvano alla chiusura. Il percorso esatto compare nel registro all'avvio.

## Versione, build e licenza

Autore, anno e licenza mostrati all'avvio sono in `src/main/resources/it/maxdev/cncbridge/version.properties`. Il numero di build sta in `build.properties`, nella stessa cartella: non è nel repository, e senza quel file la schermata iniziale mostra solo la versione. Dove il file esiste, Maven lo aumenta di 1 a ogni compilazione, anche con `crea-exe.cmd` e da IntelliJ (che esegue la fase `initialize` prima di compilare).

Apache License 2.0: vedi `LICENSE` e `NOTICE`.

## Classi condivise

Il package `core` è una copia delle classi di MiniPcbEditor: `CncMachine`, `GrblController`, `GrblSimulator`, `JobSpec`,
`SerialLink`, `MessageBar`, `AsyncSerialLink`, `SerialPorts`, `BridgeConnection`, `BridgeProtocol` e `Json`. Cambia solo il package: una modifica va
riportata in entrambi i progetti. `CncText` è invece propria di CNCBridge.
