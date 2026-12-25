"""Prepare spatial engine loops and the critical-speed tone from the local banks."""
import argparse
import importlib.util
import json
from pathlib import Path
import numpy as np
from scipy import signal
import banks

spec = importlib.util.spec_from_file_location("flight_audio", Path(__file__).with_name("flight-audio.py"))
fa = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fa)

AL = "event:/aircraft/engines/engine05_aL_31f_WEP_ai"
GE = "event:/aircraft/engines/engine05_f110_WEP_ai"
STALL = "event:/aircraft/gui/alarm_stall"
PASS = "event:/aircraft/effects/jet_plane_passby"
BOOM = "event:/aircraft/effects/plane_sonic_boom"
FLYOVERS = {**{f"passby_jet_close-{n:03d}":f"remote_overhead_close_{n}" for n in range(1,4)},
            **{f"jet_passby_far-{n:03d}":f"remote_overhead_far_{n}" for n in range(1,5)}}
BOOMS = {f"sonic_boom_{tier}-{n:03d}":f"remote_boom_{tier}_{n}"
         for tier in ("close", "far") for n in range(1,4)}
# Keep all variants in both tiers. Align the medium attacks at export time.
PASSES = {**{f"jet_passby_close-{n:03d}":f"remote_pass_close_{n}" for n in range(1,7)},
          **{f"jet_passby_med-{n:03d}":f"remote_pass_medium_{n}" for n in range(2,7)}}
SAMPLES = {
    ("effects", PASS): {**PASSES, **FLYOVERS},
    ("effects", BOOM): BOOMS,
    ("engines", AL): {"idle_su_27_exterior": "remote_al_idle", "max_su_27_exterior": "remote_al_dry",
                      "afterburner_su_27_exterior": "remote_al_burner", "jet_far_loop-001": "remote_jet_far"},
    ("engines", GE): {"idle": "remote_f110_idle", "max": "remote_f110_dry", "afterburner_loop": "remote_f110_burner"},
    ("gui", STALL): {"stall_warning-001": "stall_warning_1", "stall_warning-002": "stall_warning_2",
                     "stall_warning-003": "stall_warning_3"},
}


def select(kind, sample, links):
    for (bank, event), aliases in SAMPLES.items():
        if bank == kind and event in links and sample in aliases:
            return aliases[sample]


def flyovers(events):
    # Only the aircraft events. Similarly named missile samples also occur in guns.
    clips = {}
    for name in sorted([*FLYOVERS.values(), *BOOMS.values()]):
        group = name.rsplit("_", 1)[0]
        x = fa.audio(fa.SAMPLES / (name + ".wav")).mean(axis=1, keepdims=True)
        boom = name.startswith("remote_boom_")
        if not boom:
            window = fa.RATE // 100
            levels = x[:len(x)//window*window].reshape(-1,window).std(axis=1)
            onset = int(np.argmax(levels >= levels.max()*.16))
            x = x[max(0, onset-6)*window:]
        x = fa.ends(x, 24 if boom else 180, 3600)
        x *= min((.89 if boom else .81)/abs(x).max(), .36/x.std())
        if group not in clips:
            events[group] = {"sounds":[]}
            clips[group] = x
        events[group]["sounds"].append(fa.write_ogg(name, x))
    gap = np.zeros((fa.RATE//2,2))
    def demo(boom, rush, level, delay):
        crack = clips["remote_boom_"+boom]
        wash = (fa.audio(fa.SAMPLES / "remote_pass_close_1.wav").mean(axis=1,keepdims=True)
                if rush=="pass_close" else clips["remote_"+rush])
        at = int(delay*fa.RATE)
        track = np.zeros((max(len(crack), at+len(wash)),2))
        track[:len(crack)] += crack*level
        track[at:at+len(wash)] += wash * np.stack((np.linspace(.55,.08,len(wash)), np.linspace(.08,.55,len(wash))),axis=1)
        return track
    fa.preview("flyover-0145", [demo("close","overhead_close",.94,.15),gap,
        demo("close","pass_close",.47,.08),gap, demo("far","overhead_far",.46,.6)], .68)


def main(folder, only=False):
    aliases = {alias for group in SAMPLES.values() for alias in group.values()}
    if only:
        def extra(kind, sample, links):
            alias = select(kind, sample, links)
            return alias if alias in aliases else None
        aliases = set(FLYOVERS.values()) | set(BOOMS.values()) | {"remote_pass_close_1"}
        banks.extract(folder, extra, aliases, kinds=("effects",), catalog=None)
    else:
        banks.extract(folder, select, aliases)
    path = fa.ASSETS / "sounds.json"
    events = json.loads(path.read_text(encoding="utf8"))
    flyovers(events)
    if only:
        path.write_text(json.dumps(events, indent=2) + "\n", encoding="utf8")
        return
    for name in sorted(aliases):
        if name.startswith(("stall_", "remote_pass_", "remote_overhead_", "remote_boom_")):
            continue
        x = fa.audio(fa.SAMPLES / (name + ".wav")).mean(axis=1, keepdims=True)
        x = signal.sosfiltfilt(signal.butter(2, 20, fs=fa.RATE, btype="highpass", output="sos"), x, axis=0)
        duration = len(x) / fa.RATE
        overlap = min(.28, duration*.12)
        x = fa.loop(x, 0, duration-overlap, overlap)
        rms = .155 if name.endswith("burner") else .12 if name.endswith("dry") else .095
        x *= min(rms/x.std(), .82/abs(x).max())
        events[name] = {"sounds": [fa.write_ogg(name, x)]}
        decoded = fa.audio(fa.ASSETS / "sounds" / ("wt_" + name + ".ogg"))[:, 0]
        assert len(x) == len(decoded) and abs(decoded[0]-decoded[-1]) < 7*np.diff(decoded).std(), name
    preview = []
    for tier in ("close", "medium"):
        group = "remote_pass_" + tier
        sounds = []
        for name in sorted(PASSES.values()):
            if not name.startswith(group):
                continue
            x = fa.audio(fa.SAMPLES / (name + ".wav")).mean(axis=1, keepdims=True)
            if tier == "medium":
                window = fa.RATE // 20
                levels = x[:len(x)//window*window].reshape(-1,window).std(axis=1)
                onset = int(np.argmax(levels >= levels.max()*.25))
                # Preserve up to 150 ms before the first pronounced rise.
                x = x[max(0, onset-3)*window:]
            x = fa.ends(x, 240, 7200)
            # Equalize the loudest 100 ms across variants without compressing the tail.
            peak = x[:len(x)//4800*4800].reshape(-1,4800).std(axis=1).max()
            x *= min(.32 / peak, .80 / abs(x).max())
            sounds.append(fa.write_ogg(name, x))
            if len(sounds) == 1:
                preview.append(fa.audio(fa.ASSETS / "sounds" / ("wt_" + name + ".ogg")))
        events[group] = {"sounds": sounds}
    fa.preview("jet-pass", [preview[0], np.zeros((fa.RATE//2,2)), preview[1]*.55], .80)
    # Preserve the complete original pulses, including their inter-pulse gaps.
    variants = []
    for i in range(1,4):
        name = f"stall_warning_{i}"
        x = fa.audio(fa.SAMPLES / (name + ".wav"))
        x *= min(1, .85/abs(x).max())
        variants.append(fa.write_ogg(name,fa.ends(x,30,100)))
    events["stall_warning"] = {"sounds": variants}
    path.write_text(json.dumps(events, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("sound_dir", type=Path)
    parser.add_argument("--flyovers-only", action="store_true")
    args = parser.parse_args()
    main(args.sound_dir, args.flyovers_only)
