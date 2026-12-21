# Shinigami (死神)

**Post-match, multi-log predictive hardware diagnostics for FRC.**

Part of the **Yokai Suite** (companion to **Nurikabe**), **Shinigami** ingests an entire competition event's `.wpilog` files, benchmarks motors, named battery packs, and SystemCore CAN buses against healthy baseline logs, and ranks hardware degradation on a unified **"Higher = Worse"** risk scale ($P \in [0, 100]$).

---

## Features

* **Motor Curve-Drift Detection ($S_m$):** Fits a 3D ridge-regularized Ordinary Least Squares surface $I(V, \omega) = \alpha V + \beta \omega + \gamma \operatorname{sgn}(\omega)$ to healthy baseline logs and computes normalized $L^2$ surface drift ($\%$) and thermal climb rates per match.
* **Named Battery Degradation Tracking ($B_m$):** Groups match logs by pre-match battery ID (published via `BatterySelector`), fits internal resistance $R_{\text{int}}$ ($\text{m}\Omega$) from bus voltage sag, and tracks minimum voltage $V_{\min}$ and roboRIO brownouts ($V_{\text{bus}} < 6.8\text{ V}$).
* **SystemCore CAN Bus Health ($C_m$):** Monitors mean and peak bus utilization across `rio` and SystemCore CAN interfaces (`can0`–`can3`).
* **Unified Alert Priority Ranking ($P \in [0, 100]$):** Sorts all subsystems into **CRITICAL** ($P \ge 70$), **WATCH** ($35 \le P < 70$), and **Nominal** ($P < 35$) tiers in a ranked pit sidebar.
* **FMS Enabled-Window Gating:** Automatically discards telemetry recorded while the robot is disabled so pit testing and pre-match idle time never pollute diagnostics.

---

## Robot-Side Telemetry Contract (NT4 / `.wpilog`)

Publish the following topics under your configured `ntRoot` (default `/Shinigami`):

| Subsystem | NetworkTables Topic | Type | Description |
| :--- | :--- | :--- | :--- |
| **FMS State** | `/FMSInfo/FMSControlData` | `Integer` | Standard WPILib FMS control word (`0x01` enabled, `0x10` FMS attached) |
| **Motors** | `/Shinigami/motors/<name>/voltage` | `Double` | Applied motor voltage $V$ (Volts) |
| **Motors** | `/Shinigami/motors/<name>/current` | `Double` | Stator current $I$ (Amps) |
| **Motors** | `/Shinigami/motors/<name>/velocity` | `Double` | Rotor or mechanism velocity $\omega$ |
| **Motors** | `/Shinigami/motors/<name>/temp` | `Double` | *(Optional)* Motor temperature $T$ ($^\circ\text{C}$) |
| **Battery** | `/Shinigami/battery/name` | `String` | Canonical battery pack ID (e.g., `Bat-1`) |
| **Battery** | `/Shinigami/battery/voltage` | `Double` | Main bus voltage $V_{\text{bus}}$ (Volts) |
| **Battery** | `/Shinigami/battery/current` | `Double` | Total PDH/PDP current draw $I_{\text{total}}$ (Amps) |
| **CAN Buses** | `/Shinigami/canbus/<bus>/utilization` | `Double` | Bus utilization ($\%$) |

### Nurikabe Companion (`BatterySelector.kt`)
Drop `BatterySelector.kt` into your robot project to publish the active battery pack name pre-match and persist selections across robot code restarts:

```kotlin
private val batterySelector = BatterySelector(
    batteries = listOf("Bat-1", "Bat-2", "Bat-3", "Bat-4", "Bat-5")
)

override fun robotPeriodic() {
    batterySelector.periodic()
}
```

---

## Configuration (`shinigami.json`)

On first launch, Shinigami generates a `shinigami.json` file in the working directory if one does not already exist:

```json
{
  "title": "Shinigami — 2026 Comp Health",
  "logsDir": "./logs",
  "ntRoot": "/Shinigami",
  "includeNonFmsLogs": false,
  "motors": ["FL_Drive", "FR_Drive", "BL_Drive", "BR_Drive", "Elevator_Main"],
  "batteries": ["Bat-1", "Bat-2", "Bat-3", "Bat-4", "Bat-5"],
  "canBuses": ["rio", "can0", "can1", "can2", "can3"]
}
```

### Log Partitioning Rules
* **Baseline Logs:** Files matching `baseline*.wpilog` or `normal*.wpilog` are pooled to fit the healthy reference model. If none are present, Shinigami falls back to the first 2 FMS matches.
* **Competition Logs:** Files matching `_([PQEF])(\d+)\.wpilog$` are sorted chronologically (`P` $\to$ `Q` $\to$ `E` $\to$ `F`). Non-FMS pit logs are ignored unless `"includeNonFmsLogs": true`.

---

## Quick Start

### Prerequisites
* **JDK 21** (Temurin recommended)
* **Gradle 9.9+** (or Gradle Wrapper)
* **Python 3** *(optional, for generating synthetic test logs)*

### Run Locally
1. *(Optional)* Generate synthetic `.wpilog` files covering practice, quals, elims, and finals:
   ```bash
   python generate_mock_logs.py
   ```
2. Launch the Skiko pit dashboard:
   ```bash
   gradle run
   ```
3. Press **`R`** (or click **Reload [R]**) at any time after dropping new `.wpilog` files into `logsDir`.

---

## Standalone Windows Builds

GitHub Actions automatically builds two standalone `jpackage` Windows app-images on pushes to `main`:
* **`Shinigami-Windows`:** Clean GUI executable (`Shinigami.exe`) with no console window.
* **`Shinigami-Windows-Debug`:** Launches with an attached console window for inspecting logs and stack traces in the pits.
