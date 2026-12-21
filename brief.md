---
title: Shinigami — Architecture & Math Specification
tags:
  - frc
  - software
  - telemetry
  - shinigami
  - yokai-suite
status: scoped
---

# Shinigami (死神) — Technical Architecture & Equations

> [!abstract] Core Vision
> Post-match, multi-log predictive hardware diagnostics for FRC. **Shinigami** ingests an entire event's `.wpilog` files, benchmarks motors, named battery packs, and SystemCore CAN buses against healthy baseline logs, and ranks hardware degradation on a unified **"Higher = Worse"** risk scale.

---

## 1. Robot-Side Telemetry Contract (WPILib / NT4)

All custom topics live under a single configurable root prefix (`ntRoot`, default `/Shinigami`).

* **FMS State (Automatic):** `/FMSInfo/FMSControlData` (`Integer` bitmask)
  * `isEnabled = (word & 0x01) != 0`
  * `isAuto = (word & 0x02) != 0`
  * `isFmsAttached = (word & 0x10) != 0`
* **Motors** (for each `<name>` in `motors`):
  * `/Shinigami/motors/<name>/voltage` (`Double` — applied volts $V$)
  * `/Shinigami/motors/<name>/current` (`Double` — stator amps $I$)
  * `/Shinigami/motors/<name>/velocity` (`Double` — mechanism/rotor velocity $\omega$)
  * `/Shinigami/motors/<name>/temp` (`Double` — optional temperature $T$ in $^\circ\text{C}$)
* **Battery:**
  * `/Shinigami/battery/name` (`String` — published pre-match via **Nurikabe** `BatterySelector`)
  * `/Shinigami/battery/voltage` (`Double` — main bus voltage $V_{\text{bus}}$)
  * `/Shinigami/battery/current` (`Double` — total instantaneous PDH/PDP current $I_{\text{total}}$)
* **CAN Buses** (for each `<bus>` on SystemCore, e.g., `rio`, `can0`..`can3`):
  * `/Shinigami/canbus/<bus>/utilization` (`Double` — bus utilization $\%$)

---

## 2. Configuration & File Ingestion (`shinigami.json`)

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

### File Partitioning & Ordering Rules
1. **Baselines:** Any file matching `baseline*.wpilog` or `normal*.wpilog` is pooled to fit the healthy reference model (excluded from match timeline). *Fallback:* first 2 clean FMS matches if no explicit baseline file exists.
2. **Competition Matches:** Parsed via regex `_([PQEF])(\d+)\.wpilog$` and sorted chronologically by phase (`P` $\to$ `Q` $\to$ `E` $\to$ `F`) then match number, ignoring non-FMS pit boot logs by default.
3. **Enabled Window Gating:** All samples outside `isEnabled == true` are discarded so idle field/pit time never pollutes metrics.

---

## 3. Analysis Pipelines & Equations (`Higher = Worse`)

### A. Motor Curve-Drift Pipeline ($S_m$)

#### Step 1: Fit Baseline Response Surface ($\boldsymbol{\theta}_{\text{base}}$)
For active samples ($\vert V \vert > 1.0\text{ V}$, $\vert \omega \vert > 0.1$, $\vert I \vert > 1.0\text{ A}$) pooled across all `baseline*.wpilog` files, model motor current as a linear combination of feature vector $\mathbf{x} = (V, \omega, \operatorname{sgn}(\omega))^\top \in \mathbb{R}^3$:

$$I(V, \omega) = \alpha V + \beta \omega + \gamma \operatorname{sgn}(\omega) = \mathbf{x}^\top \boldsymbol{\theta}$$

Solve via ridge-regularized Ordinary Least Squares ($\lambda = 10^{-4}$):

$$\boldsymbol{\theta}_{\text{base}} = \left(\mathbf{X}_{\text{base}}^\top \mathbf{X}_{\text{base}} + \lambda \mathbf{I}_3\right)^{-1} \mathbf{X}_{\text{base}}^\top \mathbf{y}_{\text{base}}$$

Record the baseline operating envelope $[-V_{\max}, V_{\max}] \times [-\omega_{\max}, \omega_{\max}]$.

#### Step 2: Fit Per-Match Surface ($\boldsymbol{\theta}_m$) & Compute $L^2$ Drift Score ($S_m$)
For each individual match $m$, solve the identical $3 \times 3$ system on that match's active samples to obtain $\boldsymbol{\theta}_m$, and let $\Delta\boldsymbol{\theta}_m = \boldsymbol{\theta}_m - \boldsymbol{\theta}_{\text{base}} = (\Delta\alpha, \Delta\beta, \Delta\gamma)^\top$.

Over the symmetric operating domain $\Omega = [-V_{\max}, V_{\max}] \times [-\omega_{\max}, \omega_{\max}]$, the Gram matrix of $\{V, \omega, \operatorname{sgn}(\omega)\}$ is:

$$\mathbf{G} = \frac{1}{\vert \Omega \vert} \iint_{\Omega} \mathbf{x}\mathbf{x}^\top \, dV \, d\omega = \begin{pmatrix} \frac{1}{3} V_{\max}^2 & 0 & 0 \\ 0 & \frac{1}{3} \omega_{\max}^2 & \frac{1}{2} \omega_{\max} \\ 0 & \frac{1}{2} \omega_{\max} & 1 \end{pmatrix}$$

Expanding $\mathbf{v}^\top \mathbf{G} \mathbf{v}$ gives the exact closed-form quadratic functional:

$$Q(\mathbf{v}) = \mathbf{v}^\top \mathbf{G} \mathbf{v} = \frac{1}{3} v_1^2 V_{\max}^2 + \frac{1}{3} v_2^2 \omega_{\max}^2 + v_2 v_3 \omega_{\max} + v_3^2$$

The normalized dimensionless **Motor Drift Score** ($S_m \ge 0$, in $\%$) is:

$$S_m = 100 \times \frac{\sqrt{Q(\Delta\boldsymbol{\theta}_m)}}{\sqrt{Q(\boldsymbol{\theta}_{\text{base}})}}$$

* **Thermal Metrics (per match):**
  * Peak Temperature: $T_{\text{peak}} = \max_t T(t)$
  * Thermal Climb Rate: $\dot{T} = \frac{T_{\text{peak}} - T_{\text{start}}}{\Delta t_{\text{enabled, min}}}$ ($^\circ\text{C/min}$)

---

### B. Named Battery Pipeline ($B_m$)

Matches are grouped by the pre-match `battery/name` string. For each match $m$, fit the linear voltage-sag model across enabled $(I_{\text{total}}, V_{\text{bus}})$ samples:

$$V_{\text{bus}} = V_0 - R_{\text{int}} \cdot I_{\text{total}}$$

where the internal resistance in milliohms ($\text{m}\Omega$) is:

$$R_{\text{int}} = -1000 \cdot \frac{\sum_{i=1}^{N} (I_i - \bar{I})(V_i - \bar{V})}{\sum_{i=1}^{N} (I_i - \bar{I})^2}$$

Collapse internal resistance, deep voltage sag ($V_{\min} = \min_t V_{\text{bus}}(t)$), and roboRIO brownout count ($N_{\text{brownouts}}$, where $V_{\text{bus}} < 6.8\text{ V}$) into one per-match **Battery Score** ($B_m$):

$$B_m = R_{\text{int}} + 15 \cdot \max\big(0,\, 10.5 - V_{\min}\big) + 25 \cdot N_{\text{brownouts}}$$

---

### C. CAN Bus Pipeline ($C_m$)

For each SystemCore CAN bus $b$ in match $m$, compute enabled mean utilization $\mu_{\text{CAN}}$ and peak utilization $u_{\text{peak}}$:

$$C_m = \mu_{\text{CAN}} + 0.5 \cdot \max\big(0,\, u_{\text{peak}} - 80\big)$$

---

## 4. Unified Alert Priority Ranking ($P \in [0, 100]$)

All subsystems map onto a single risk scale $P \in [0, 100]$ so alerts sort by true match-ending severity:

* **Motor Priority ($P_{\text{motor}}$):**
  $$P_{\text{motor}} = \operatorname{clamp}\!\left(\max\Big(2.5 \cdot S_{\text{latest}},\;\; 4.0 \cdot \max(0,\, S_{\text{latest}} - S_{\text{prev}}),\;\; 2.0 \cdot \max(0,\, T_{\text{peak}} - 50)\Big),\; 0,\; 100\right)$$

* **Battery Priority ($P_{\text{battery}}$):**
  $$B_{\text{eff}} = 0.7 \cdot B_{\text{latest}} + 0.3 \cdot \bar{B}_{\text{all}}$$
  $$P_{\text{battery}} = \begin{cases} \max\big(85,\, \operatorname{clamp}(4.0 \cdot (B_{\text{eff}} - 12),\, 0,\, 100)\big) & \text{if } N_{\text{brownouts, total}} > 0 \\ \operatorname{clamp}\big(4.0 \cdot (B_{\text{eff}} - 12),\, 0,\, 100\big) & \text{otherwise} \end{cases}$$
  *(+5 recency boost if the battery was used in the latest match.)*

* **CAN Bus Priority ($P_{\text{can}}$):**
  $$P_{\text{can}} = \operatorname{clamp}\!\left(\max\Big(2.0 \cdot \max(0,\, \mu_{\text{latest}} - 45),\;\; 3.0 \cdot \max(0,\, u_{\text{peak, latest}} - 65),\;\; 3.5 \cdot \max(0,\, \mu_{\text{latest}} - \mu_{\text{base}})\Big),\; 0,\; 100\right)$$

### Alert Tiers
* $P \ge 70$: **CRITICAL** (Red — inspect mechanism / pull battery before next match)
* $35 \le P < 70$: **WATCH** (Amber — trending worse or recent jump)
* $P < 35$: **Nominal** (Hidden from alert sidebar)

---

## 5. Implementation Checklist

- [ ] **Nurikabe Companion Module:** `BatterySelector.kt` publishing canonical battery names to `/Shinigami/battery/name`.
- [ ] **Project Scaffold:** `shell.nix`, `settings.gradle.kts`, `build.gradle.kts` (`wpiutil` `DataLogReader` + `Skiko` + bundled `DejaVuSans` fonts).
- [ ] **Analyzer Engine:** `WpiLogAnalyzer.kt` implementing `.wpilog` parsing, $3 \times 3$ OLS solver, $S_m / B_m / C_m$ scoring, and $P \in [0, 100]$ alert ranking.
- [ ] **Skiko Pit UI:** `ReaperRenderer.kt` + `Main.kt` (Left: Ranked Alerts Sidebar; Top: Critical Alert Banner; Main: `Motors` | `Batteries` | `CAN Buses` tabs + `Q1 -> Finals` trend plots).
- [ ] **Test Suite & CI:** Synthetic `.wpilog` generator (`generate_mock_logs.py`) + GitHub Actions `jpackage` workflow (`Shinigami-Windows` & `Shinigami-Windows-Debug`).
