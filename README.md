# CNCBridge

**English** | [Italiano](README.it.md)

Runs on the computer connected by USB to a GRBL 1.1 CNC, and carries out the commands that [MiniPcbEditor](https://github.com/maxLicch/MiniPcbEditor) sends over the network. You draw on one computer and mill on another. Version 0.4 beta.

![CNCBridge connected to the simulator](docs/images/window.png)

## Download

**You do not need to compile anything, and you do not need Java.** On Windows (x64):

1. Open the [Releases](https://github.com/maxLicch/CNCBridge/releases) page and download `CNCBridge-0.4-beta-windows-x64.zip`.
2. Extract the **whole folder** on the CNC computer: the program uses the DLLs and the `lib` folder next to it.
3. Run `CNCBridge.exe`.

The executable is for Windows only and is not digitally signed, so Windows may show a warning the first time.
On other systems, [build the JAR](#build-from-source).

## ⚠️ Safety

This is beta software and it moves a real machine. Use it at your own risk.

- **Never leave the machine unattended**: a person must watch every job from start to finish.
- The Stop, Pause and RESET buttons of the program **do not replace the physical emergency stop**. Keep it within reach.
- **Zero Z again after every tool change**: with a wrong zero, the "safe" height can be inside the material.
- Check the preview first and try the job with `SIMULATOR` or above the material.
- Wear eye protection, keep hands, hair and clothing away from the spindle, and extract the dust: FR4 dust contains glass fibre.
- Tested mainly with a milling cutter. It is not meant for laser machines.
- Use the network connection only on a trusted local network: traffic is not encrypted. Do not open the port on your router.

## How to use it

1. Choose the USB port and press **Connect the CNC** (`SIMULATOR` to try without a machine).
2. In MiniPcbEditor, open the CNC panel, tab **Connection**, choose the network and enter the address, port and access code shown by CNCBridge.
3. When a job arrives, fit the bit, zero Z with the jog and press **Start phase**.

## How it behaves

- **Jobs arrive complete** and run from here: if the network drops, they go on.
- **One phase per bit**: between phases the machine is stopped and free for jog and zeroing.
- **Continuous jog** stops if for 300 ms nothing confirms that the button is still pressed.
- **Several editors**: the first one is in control; the others watch, and can pause and stop.
- **USB unplugged, reset or restart**: the job is interrupted and does not resume by itself.
- Every line sent to the CNC, every reply and the percentage are shown in the window.

## Technology

| | |
|---|---|
| Language | Java 21 |
| User interface | Swing with [FlatLaf](https://www.formdev.com/flatlaf/), in English, Italian and Spanish |
| Serial port | [jSerialComm](https://fazecast.github.io/jSerialComm/) |
| Machine protocol | GRBL 1.1 |
| Network | TCP, port 4210, one JSON object per line; the access code is checked with HMAC-SHA256 and never travels on the network |
| Build | Maven |
| Windows executable | GraalVM Native Image |

## Build from source

You need Java 21 and Maven.

```bash
mvn package
java -jar target/CNCBridge.jar
```

In IntelliJ IDEA, open the folder and run `it.maxdev.cncbridge.CncBridge`.

On Linux, your user needs access to the serial port: `sudo usermod -aG dialout $USER`, then log in again.

**Windows executable**: with GraalVM 21 and Visual Studio 2022 (Desktop development with C++), run `crea-exe.cmd`. The result is `target/CNCBridge-windows.zip`.

Settings are stored in `~/.cncbridge/bridge.properties`. More details in the [Italian page](README.it.md).

## License

Copyright 2027 Massimiliano Licchiello. Apache License 2.0: see [LICENSE](LICENSE) and [NOTICE](NOTICE).
