
import math
import os
import random
import shutil
import struct
import zlib
from dataclasses import dataclass


def make_record(entry: int, timestamp_us: int, payload: bytes) -> bytes:
    entry_b = entry.to_bytes(4, "little").rstrip(b"\x00") or b"\x00"
    size_b = len(payload).to_bytes(4, "little").rstrip(b"\x00") or b"\x00"
    ts_b = timestamp_us.to_bytes(8, "little").rstrip(b"\x00") or b"\x00"

    header_bits = (
        (len(entry_b) - 1)
        | ((len(size_b) - 1) << 2)
        | ((len(ts_b) - 1) << 4)
    )
    return bytes([header_bits]) + entry_b + size_b + ts_b + payload


def make_start_record(entry: int, name: str, type_str: str, metadata: str = "", ts_us: int = 0) -> bytes:
    name_b = name.encode("utf-8")
    type_b = type_str.encode("utf-8")
    meta_b = metadata.encode("utf-8")
    payload = (
        b"\x00"
        + struct.pack("<I", entry)
        + struct.pack("<I", len(name_b)) + name_b
        + struct.pack("<I", len(type_b)) + type_b
        + struct.pack("<I", len(meta_b)) + meta_b
    )
    return make_record(0, ts_us, payload)


@dataclass
class MatchScenario:
    filename: str
    battery_name: str
    is_fms: bool = True
    # Motor drag/friction multipliers (1.0 = healthy baseline) & end temperatures (°C)
    elevator_drift: float = 1.0
    elevator_temp_end: float = 36.0
    fl_drive_drift: float = 1.0
    fl_drive_temp_end: float = 38.0
    # Battery internal resistance (mOhm), deep sag voltage, & number of brownout events
    bat_rint_mohm: float = 13.5
    bat_sag_volts: float = 0.0
    bat_brownouts: int = 0
    # CAN utilization peaks (%)
    can2_peak: float = 34.0
    can0_mean: float = 24.0


def generate_wpilog(logs_dir: str, sc: MatchScenario):
    filepath = os.path.join(logs_dir, sc.filename)
    os.makedirs(logs_dir, exist_ok=True)

    motors = ["FL_Drive", "FR_Drive", "BL_Drive", "BR_Drive", "Elevator_Main"]
    buses = ["rio", "can0", "can1", "can2", "can3"]

    buf = bytearray()
    buf += b"WPILOG" + struct.pack("<H", 0x0100) + struct.pack("<I", 0)

    next_id = 1

    def reg(name: str, dtype: str) -> int:
        nonlocal next_id
        eid = next_id
        next_id += 1
        buf.extend(make_start_record(eid, name, dtype))
        return eid

    fms_id = reg("/FMSInfo/FMSControlData", "int64")
    bat_name_id = reg("/Shinigami/battery/name", "string")
    bat_v_id = reg("/Shinigami/battery/voltage", "double")
    bat_i_id = reg("/Shinigami/battery/current", "double")

    motor_ids = {
        m: (
            reg(f"/Shinigami/motors/{m}/voltage", "double"),
            reg(f"/Shinigami/motors/{m}/current", "double"),
            reg(f"/Shinigami/motors/{m}/velocity", "double"),
            reg(f"/Shinigami/motors/{m}/temp", "double"),
        )
        for m in motors
    }
    can_ids = {b: reg(f"/Shinigami/canbus/{b}/utilization", "double") for b in buses}

    fms_base = 0x10 if sc.is_fms else 0x00
    rng = random.Random(zlib.crc32(sc.filename.encode('utf-8')))

    # 1) PRE-MATCH DISABLED WINDOW (0.0s -> 15.0s) — injects bogus values to verify enabled gating
    buf.extend(make_record(bat_name_id, 50_000, sc.battery_name.encode("utf-8")))
    buf.extend(make_record(fms_id, 50_000, struct.pack("<q", fms_base)))
    buf.extend(make_record(bat_v_id, 500_000, struct.pack("<d", 5.0)))
    buf.extend(make_record(bat_i_id, 500_000, struct.pack("<d", 300.0)))
    buf.extend(make_record(motor_ids["FR_Drive"][3], 500_000, struct.pack("<d", 99.0)))
    buf.extend(make_record(can_ids["rio"], 500_000, struct.pack("<d", 99.0)))

    # 2) AUTONOMOUS ENABLED (15.0s -> 30.0s, bit 0x01 | 0x02)
    buf.extend(make_record(fms_id, 15_000_000, struct.pack("<q", fms_base | 0x03)))

    # 3) TELEOP ENABLED (30.0s -> 150.0s, bit 0x01)
    buf.extend(make_record(fms_id, 30_000_000, struct.pack("<q", fms_base | 0x01)))

    start_s = 15.0
    duration_s = 135.0
    dt = 0.05
    steps = int(duration_s / dt)

    # Realistic 250ms (5-step) brownout windows
    brownout_steps = set()
    for k in range(sc.bat_brownouts):
        center = int(steps * (0.28 + 0.22 * k))
        for offset in range(-2, 3):
            brownout_steps.add(center + offset)

    # Track physical motor velocities with inertia so V and w vary independently across (V, w) space
    velocities = {m: 0.0 for m in motors}
    temps = {m: 26.0 + rng.uniform(-1.0, 1.0) for m in motors}

    for step in range(steps):
        t = start_s + step * dt
        ts_us = int(t * 1_000_000)
        frac = step / steps

        # Simulate realistic 8-second scoring cycles: sprint -> score/pause -> return
        cycle_phase = (t % 8.0) / 8.0
        is_idle = 0.42 < cycle_phase < 0.56 or 0.88 < cycle_phase

        total_current = 12.0 + rng.uniform(0.0, 3.0)

        for idx, m in enumerate(motors):
            v_id, i_id, w_id, t_id = motor_ids[m]
            drift = when_motor_drift(m, sc)

            if is_idle:
                v = 0.0
            elif m == "Elevator_Main":
                # Elevator lifts up (0.56..0.72) and lowers down (0.72..0.88)
                if 0.56 <= cycle_phase < 0.72:
                    v = 9.5 + 1.5 * math.sin(12.0 * t)
                elif 0.72 <= cycle_phase <= 0.88:
                    v = -6.0 + 1.0 * math.cos(10.0 * t)
                else:
                    v = 0.0
            else:
                # Drivetrain: forward sprint (0.0..0.42), reverse return (0.56..0.88)
                dir_sign = 1.0 if cycle_phase <= 0.42 else -1.0
                throttle = 0.55 + 0.45 * abs(math.sin(1.4 * t + idx * 0.4))
                v = dir_sign * 11.5 * throttle

            # Simulate varying external load (defense pushing, carpet resistance, game piece weight)
            ext_load = 0.4 + 0.6 * (0.5 + 0.5 * math.sin(0.53 * t + idx * 1.9))

            # First-order mechanical inertia update: dw/dt breaks collinearity between V and w
            tau = 0.28 if m != "Elevator_Main" else 0.16
            target_w = (44.0 * (v / 12.0)) / (1.0 + 0.25 * ext_load * drift)
            velocities[m] += (dt / tau) * (target_w - velocities[m])
            w = velocities[m] + (rng.uniform(-0.25, 0.25) if abs(v) > 0.1 else 0.0)

            # Electromechanical motor law: I = (V - k_v * w) / R_armature * drift + Coulomb friction
            if abs(v) < 0.2 and abs(w) < 0.1:
                current = 0.0
            else:
                sgn_w = 1.0 if w >= 0 else -1.0
                # Baseline: alpha = 3.1 A/V, beta = -0.62 A/(rad/s), gamma = 1.8 A
                base_i = 3.1 * v - 0.62 * w + 1.8 * sgn_w
                current = base_i * drift + rng.uniform(-0.3, 0.3)

            total_current += abs(current)

            # Thermal rise proportional to I^2 heating toward scenario end temperature
            temp_target = when_motor_temp(m, sc)
            temps[m] += (dt / duration_s) * (temp_target - 26.0) * (0.6 + 0.8 * (abs(current) / 25.0))

            buf.extend(make_record(v_id, ts_us, struct.pack("<d", v)))
            buf.extend(make_record(w_id, ts_us, struct.pack("<d", w)))
            buf.extend(make_record(i_id, ts_us, struct.pack("<d", current)))
            if step % 10 == 0:
                buf.extend(make_record(t_id, ts_us, struct.pack("<d", temps[m])))

        # Battery voltage sag: V_bus = V_0 - R_int * I_total
        v_bus = 12.80 - (sc.bat_rint_mohm / 1000.0) * total_current + rng.uniform(-0.03, 0.03)
        if sc.bat_sag_volts > 0.0 and 0.58 < frac < 0.64:
            v_bus = min(v_bus, sc.bat_sag_volts)
        if step in brownout_steps:
            v_bus = 6.45

        buf.extend(make_record(bat_i_id, ts_us, struct.pack("<d", total_current)))
        buf.extend(make_record(bat_v_id, ts_us, struct.pack("<d", v_bus)))

        for b in buses:
            if b == "can2":
                util = 28.0 + (sc.can2_peak - 28.0) * math.exp(-((frac - 0.72) ** 2) / 0.008) + rng.uniform(-0.7, 0.7)
            elif b == "can0":
                util = sc.can0_mean + 4.5 * math.sin(1.7 * t) + rng.uniform(-0.9, 0.9)
            else:
                util = 21.0 + rng.uniform(-1.2, 1.2)
            buf.extend(make_record(can_ids[b], ts_us, struct.pack("<d", max(0.0, util))))

    # 4) POST-MATCH DISABLED WINDOW (150.0s -> 165.0s)
    end_us = int((start_s + duration_s) * 1_000_000)
    buf.extend(make_record(fms_id, end_us, struct.pack("<q", fms_base)))
    buf.extend(make_record(bat_v_id, end_us + 1_000_000, struct.pack("<d", 4.5)))

    with open(filepath, "wb") as f:
        f.write(buf)
    print(f"Generated {filepath}")


def when_motor_drift(motor: str, sc: MatchScenario) -> float:
    if motor == "Elevator_Main":
        return sc.elevator_drift
    if motor == "FL_Drive":
        return sc.fl_drive_drift
    return 1.0


def when_motor_temp(motor: str, sc: MatchScenario) -> float:
    if motor == "Elevator_Main":
        return sc.elevator_temp_end
    if motor == "FL_Drive":
        return sc.fl_drive_temp_end
    return 36.0


if __name__ == "__main__":
    LOGS_DIR = "logs"
    if os.path.exists(LOGS_DIR):
        shutil.rmtree(LOGS_DIR)

    scenarios = [
        # Healthy baseline logs
        MatchScenario("baseline_shop_1.wpilog", "Bat-1"),
        MatchScenario("normal_driver_practice.wpilog", "Bat-2"),

        # Non-FMS pit boot (ignored when includeNonFmsLogs = false)
        MatchScenario("pit_test_boot.wpilog", "Bat-5", is_fms=False, elevator_drift=2.5, elevator_temp_end=95.0),

        # Practice
        MatchScenario("2026njrob_P1.wpilog", "Bat-1", elevator_drift=1.01, elevator_temp_end=37.0, bat_rint_mohm=13.8),

        # Quals Q1 -> Q6 (shuffled order to test P -> Q -> E -> F sorting)
        MatchScenario("2026njrob_Q4.wpilog", "Bat-1", elevator_drift=1.18, elevator_temp_end=51.0, bat_rint_mohm=14.5, can0_mean=34.0),
        MatchScenario("2026njrob_Q1.wpilog", "Bat-1", elevator_drift=1.02, elevator_temp_end=38.0, bat_rint_mohm=14.0, can2_peak=36.0),

        MatchScenario("2026njrob_Q6.wpilog", "Bat-2", elevator_drift=1.34, elevator_temp_end=60.0, bat_rint_mohm=16.8, can2_peak=79.0),
        MatchScenario("2026njrob_Q2.wpilog", "Bat-2", elevator_drift=1.04, elevator_temp_end=40.5, bat_rint_mohm=15.2, can2_peak=38.0),
        MatchScenario("2026njrob_Q5.wpilog", "Bat-3", elevator_drift=1.26, elevator_temp_end=56.0, bat_rint_mohm=28.5, bat_sag_volts=9.4, bat_brownouts=1),
        MatchScenario("2026njrob_Q3.wpilog", "Bat-3", elevator_drift=1.09, elevator_temp_end=45.0, bat_rint_mohm=21.0, bat_sag_volts=10.1),

        # Elims & Finals
        MatchScenario("2026njrob_E1.wpilog", "Bat-4", elevator_drift=1.41, elevator_temp_end=64.0, fl_drive_drift=1.16, fl_drive_temp_end=53.0, bat_rint_mohm=15.5, can2_peak=84.0),
        MatchScenario("2026njrob_F1.wpilog", "Bat-1", elevator_drift=1.52, elevator_temp_end=71.0, fl_drive_drift=1.24, fl_drive_temp_end=58.0, bat_rint_mohm=15.0, can0_mean=52.0, can2_peak=88.0),
    ]

    for scenario in scenarios:
        generate_wpilog(LOGS_DIR, scenario)

    print(f"\\nGenerated {len(scenarios)} realistic match logs in ./{LOGS_DIR}")

